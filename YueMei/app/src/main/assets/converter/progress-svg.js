// Read local vector progress/clock art only. The template receives raster layers
// or, for expression/clock art, SVG frames rendered without arbitrary code.
(function (global) {
  "use strict";
  var SVG_NS = "http://www.w3.org/2000/svg";
  var shapes = new Set("svg g defs path rect line ellipse polygon circle polyline use clipPath text tspan symbol linearGradient stop".split(" "));
  var attrs = new Set(("xmlns xmlns:xlink id viewBox d x y width height cx cy rx ry r points x1 y1 x2 y2 " +
    "transform fill fill-rule fill-opacity stroke stroke-linecap stroke-linejoin stroke-width stroke-opacity " +
    "stroke-miterlimit stroke-dasharray opacity clip-path href xlink:href " +
    "data-progress data-progress-dir data-progress-invert preserveAspectRatio text-anchor font-size font-family font-weight " +
    "clipPathUnits stop-color stop-opacity offset").split(" "));
  var local = /^#[\w.-]+$/;
  var paint = /^(?:#[\da-f]{3,8}|[a-z]+|rgba?\([\d., %]+\)|hsla?\([\d., %]+\)|url\(#[\w.-]+\))$/i;
  function bad(message) { throw Error(message); }

  // Validate with the same arithmetic grammar that will run in the reader.
  function readExpressions(text) {
    var validation = { count: 0, vars: new Set() };
    frame(text, 0, "", null, validation);
    if ((text.match(/\{=/g) || []).length !== validation.count) bad("进度图表达式不完整或含不支持的写法");
    return validation;
  }

  function safePaint(value) {
    var v = String(value || "").trim();
    return v === "" || paint.test(v);
  }

  function tailIsSafe(tail) {
    var text = String(tail || "").replace(/<!--[\s\S]*?-->/g, "");
    if (text.trim() === "") return true;
    if (/<!|<\?/i.test(text)) bad("进度图只支持静态 SVG 图形。");
    if (/<svg\b/i.test(text)) bad("进度图只支持静态 SVG 图形。");
    readExpressions(text);
    var rest = text.replace(/<\/?([^\s/>]+)([^>]*)>/g, function (all, name, rawAttrs) {
      if (!shapes.has(name)) bad("进度图只支持静态 SVG 图形。");
      if (/^\s*$/.test(rawAttrs) || /^\s*\/\s*$/.test(rawAttrs)) return "";
      if (/^\s*$/.test(rawAttrs.replace(/\/\s*$/, ""))) return "";
      var re = /([A-Za-z_:][\w:.-]*)\s*=\s*(?:"([^"]*)"|'([^']*)')/g, m;
      var attrsSeen = 0;
      while ((m = re.exec(rawAttrs)) !== null) {
        attrsSeen++;
        var attr = m[1], value = (m[2] !== undefined ? m[2] : m[3]) || "";
        if (!attrs.has(attr)) bad("进度图含不支持的属性或外部引用：" + attr);
        if (attr === "href" || attr === "xlink:href") {
          if (!local.test(value.trim()) || name !== "use") bad("进度图引用无效或存在外部引用。" + attr);
        }
        if (attr === "clip-path" && !/^url\(#[\w.-]+\)$/.test(value.trim())) bad("进度图含不支持的属性或外部引用：" + attr);
        if (/^(fill|stroke|stop-color)$/.test(attr) && !safePaint(value)) bad("进度图含不支持的属性或外部引用：" + attr);
      }
      if ((rawAttrs.match(/=/g) || []).length !== attrsSeen) bad("进度图含不支持的属性或外部引用。");
      return "";
    });
    if (/[<>]/.test(rest)) bad("进度图 SVG 结构无效或过于复杂。");
    return text.trim().charAt(0) === "<" && text.trim().charAt(1) === "/";
  }

  function parse(text) {
    if (typeof text !== "string" || text.length > 524288 || /<!DOCTYPE|<!ENTITY|<\?/i.test(text.replace(/^\s*<\?xml\s[^?]*\?>/i, "")))
      bad("进度图文件过大或包含不允许的 XML 声明。");
    var start = text.indexOf("<svg");
    if (start < 0) bad("请添加含 SVG 图案的进度条 TXT 或 SVG 文件。");
    var close = text.indexOf("</svg>", start);
    var src = close < 0 ? text.slice(start) : text.slice(start, close + 6);
    var tail = close < 0 ? "" : text.slice(close + 6);
    if (tail.trim() !== "") {
      var safeTail = tailIsSafe(tail);
      if (!safeTail) bad("进度条 SVG 结构无效或过于复杂。");
    }
    // The seal sample has duplicated closing markup after its first complete </svg>.
    // It is ignored only after the same whitelist/expression checks as the kept SVG.

    var before = readExpressions(src);
    src = src.replace(/\u00a0/g, " ").replace(/\{w\}/g, "254").replace(/\{h\}/g, "12.7");
    var doc = new DOMParser().parseFromString(src, "image/svg+xml");
    var root = doc.documentElement;
    if (!root || root.localName !== "svg" || doc.querySelector("parsererror") || doc.querySelectorAll("*").length > 2000)
      bad("进度条 SVG 结构无效或过于复杂。");

    // Provenance metadata is nonvisual. Never pass its contents to the renderer.
    for (var meta of doc.querySelectorAll("metadata")) meta.remove();
    if (root.getAttribute("xmlns:c2pa") === "http://c2pa.org/manifest") root.removeAttribute("xmlns:c2pa");

    var all = Array.from(doc.querySelectorAll("*"));
    for (var node of all) {
      var name = node.localName || node.nodeName;
      if (node.namespaceURI !== SVG_NS || !shapes.has(name) || (node !== root && name === "svg"))
        bad("进度图只支持静态 SVG 图形。");
      for (var a of node.attributes) {
        var value = String(a.value || "").trim();
        if (!attrs.has(a.name)) bad("进度图含不支持的属性或外部引用：" + a.name);
        if (a.localName === "href" && (!local.test(value) || name !== "use"))
          bad("进度图引用无效或存在外部引用。" + a.name);
        if (a.name === "clip-path" && !/^url\(#[\w.-]+\)$/.test(value))
          bad("进度图含不支持的属性或外部引用：" + a.name);
        if (/^(fill|stroke|stop-color)$/.test(a.name) && !safePaint(value))
          bad("进度图含不支持的属性或外部引用：" + a.name);
      }
      if (name === "use") {
        var ref = node.getAttribute("href") || node.getAttribute("xlink:href");
        if (!ref) bad("进度图引用无效或存在外部引用。");
        var target = doc.getElementById(ref.slice(1));
        if (!target || target.localName === "use" || target.querySelector("use"))
          bad("进度图引用无效或存在外部引用。");
      }
    }

    var box = (root.getAttribute("viewBox") || "").trim().split(/[\s,]+/).map(Number);
    var width = box.length === 4 ? box[2] : NaN, height = box.length === 4 ? box[3] : NaN;
    if (box.length !== 4 || !box.every(Number.isFinite) || !(width > 0 && height > 0 && width / height >= 1 / 512 && width / height <= 512))
      bad("进度图缺少有效的 viewBox。");

    // data-progress layers keep their old strict consistency check.
    var layers = Array.from(doc.querySelectorAll("[data-progress]"));
    var dataScope;
    if (layers.length > 0) {
      dataScope = layers[0].getAttribute("data-progress");
      var dir = layers[0].getAttribute("data-progress-dir") || "ltr";
      var inverted = function (n) { return /^(true|1)$/i.test(n.getAttribute("data-progress-invert") || ""); };
      if (!["chapter", "book"].includes(dataScope) || !["ltr", "rtl", "ttb", "btt"].includes(dir) ||
          layers.some(function (el) {
            return el.getAttribute("data-progress") !== dataScope ||
              (el.getAttribute("data-progress-dir") || "ltr") !== dir ||
              inverted(el) !== inverted(layers[0]);
          }))
        bad("进度图需标记统一的章节或全书进度和方向。");
    }

    var vars = before.vars, hasClock = vars.has("hour") || vars.has("minute");
    var hasChapter = vars.has("chapterPct"), hasBook = vars.has("bookPct") || vars.has("bookPercent");
    var hasTime = /\{time\}/.test(src);
    if ((hasClock && (hasChapter || hasBook)) || (hasChapter && hasBook))
      bad("进度图表达式变量范围混用。");
    var scope;
    if (hasClock || (hasTime && !hasChapter && !hasBook)) scope = "clock";
    else if (hasBook) scope = "book";
    else if (hasChapter) scope = "chapter";
    else if (dataScope) scope = dataScope;
    else if (before.count > 0) scope = "chapter";
    if (!scope) bad("进度图需标记统一的章节或全书进度和方向。");
    if (dataScope && scope !== "clock" && dataScope !== scope)
      bad("进度图需标记统一的章节或全书进度和方向。");

    var dynamic = before.count > 0 || hasTime;
    if (dynamic) {
      // Keep the viewBox and the expressions; image/export callers size the root.
      root.removeAttribute("width");
      root.removeAttribute("height");
      return { svg: new XMLSerializer().serializeToString(root), scope: scope, width: width, height: height, dynamic: true };
    }
    return { svg: new XMLSerializer().serializeToString(root), scope: scope, width: width, height: height };
  }

  // Standalone pure function: safe to embed through Function.prototype.toString().
  function frame(svg, pct, color, date, validation) {
    function fail(expr) { throw Error("进度图表达式无效：" + expr); }
    function numberToken(c) { return /[0-9.]/.test(c); }
    function evaluate(expr, values) {
      var s = String(expr || ""), i = 0, tokens = [];
      while (i < s.length) {
        var c = s.charAt(i);
        if (/\s/.test(c)) { i++; continue; }
        if (numberToken(c)) {
          var j = i;
          while (j < s.length && numberToken(s.charAt(j))) j++;
          var raw = s.slice(i, j);
          if (!/^(?:\d+(?:\.\d*)?|\.\d+)$/.test(raw)) fail(expr);
          tokens.push({ t: "num", v: parseFloat(raw) });
          i = j;
          continue;
        }
        if (/[A-Za-z_]/.test(c)) {
          var k = i;
          while (k < s.length && /[A-Za-z0-9_]/.test(s.charAt(k))) k++;
          tokens.push({ t: "id", v: s.slice(i, k) });
          i = k;
          continue;
        }
        if ("+-*/(),".indexOf(c) >= 0) { tokens.push({ t: c }); i++; continue; }
        fail(expr);
      }
      tokens.push({ t: "end" });
      var at = 0;
      function peek() { return tokens[at]; }
      function take(T) { if (!tokens[at] || tokens[at].t !== T) fail(expr); at++; }
      function add() {
        var v = mul();
        while (peek().t === "+" || peek().t === "-") {
          var op = tokens[at++].t, r = mul();
          v = op === "+" ? v + r : v - r;
        }
        return v;
      }
      function mul() {
        var v = unary();
        while (peek().t === "*" || peek().t === "/") {
          var op = tokens[at++].t, r = unary();
          v = op === "*" ? v * r : v / r;
        }
        return v;
      }
      function unary() {
        if (peek().t === "+") { at++; return unary(); }
        if (peek().t === "-") { at++; return -unary(); }
        return primary();
      }
      function primary() {
        var tok = tokens[at];
        if (!tok) fail(expr);
        if (tok.t === "num") { at++; return tok.v; }
        if (tok.t === "id") {
          at++;
          var name = tok.v;
          if (peek().t === "(") {
            at++;
            var args = [];
            if (peek().t !== ")") {
              args.push(add());
              while (peek().t === ",") { at++; args.push(add()); }
            }
            take(")");
            if (name === "round") {
              if (args.length !== 1) fail(expr);
              return Math.round(args[0]);
            }
            if (name === "min" || name === "max") {
              if (args.length < 1) fail(expr);
              return name === "min" ? Math.min.apply(null, args) : Math.max.apply(null, args);
            }
            fail(expr);
          }
          if (!Object.prototype.hasOwnProperty.call(values, name)) fail(expr);
          if (validation) validation.vars.add(name);
          return values[name];
        }
        if (tok.t === "(") {
          at++;
          var v = add();
          take(")");
          return v;
        }
        fail(expr);
      }
      var result = add();
      if (peek().t !== "end") fail(expr);
      return result;
    }
    function format(n) {
      if (!isFinite(n)) return "0";
      var v = Math.round(n * 1000) / 1000;
      return String(Object.is(v, -0) ? 0 : v);
    }
    function safeColor(value) {
      var v = String(value || "").trim();
      return /^(?:#[\da-f]{3,8}|[a-z]+|rgba?\([\d., %]+\)|hsla?\([\d., %]+\))$/i.test(v) ? v : "#555555";
    }
    var percent = Number(pct);
    if (!isFinite(percent)) percent = 0;
    percent = Math.max(0, Math.min(100, percent));
    var d = date instanceof Date ? date : (date == null ? new Date() : new Date(date));
    if (!(d instanceof Date) || !isFinite(d.getTime())) d = new Date();
    var h = d.getHours(), m = d.getMinutes();
    var time = (h < 10 ? "0" : "") + h + ":" + (m < 10 ? "0" : "") + m;
    var values = { chapterPct: percent, bookPct: percent, bookPercent: percent, hour: h, minute: m };
    var out = String(svg == null ? "" : svg).replace(/\{=\s*([^{}]+)\}/g, function (all, expr) {
      if (validation) {
        validation.count++;
        return format(evaluate(expr, values));
      }
      try { return format(evaluate(expr, values)); } catch (e) { return "0"; }
    });
    out = out.replace(/currentColor/gi, safeColor(color));
    out = out.replace(/\{time\}/g, time);
    return out;
  }

  global.ProgressSvg = { parse: parse, frame: frame };
})(globalThis);

// Motion is stored as data, never injected as SVG markup or executable code.
// Keep paint self-contained: exported templates call it without the editor.
globalThis.ProgressSvg.paint = function paint(el, pct, frame, data, color) {
  if (!el || !data || typeof frame !== 'function') return;
  try {
    var clock = data.startsWith('clock:');
    var svg = decodeURIComponent(data.slice(data.indexOf(':') + 1));
    var now = new Date();
    var ink = color || (el.isConnected && getComputedStyle(el).color) || '#555555';
    var picture = frame(svg, pct, ink, now);
    var url = 'url("data:image/svg+xml;charset=utf-8,' + encodeURIComponent(picture) + '")';
    el.style.setProperty('--op-frame', url);
    if (clock && typeof setTimeout === 'function') {
      clearTimeout(el.__opTick);
      el.__opTick = setTimeout(function () {
        if (el.isConnected && el.style.getPropertyValue('--op-frame') === url)
          paint(el, pct, frame, data, color);
      }, 60100 - now.getSeconds() * 1000 - now.getMilliseconds());
    }
  } catch (_) { el.style.removeProperty('--op-frame'); }
};

globalThis.ProgressSvg.motion = function (parsed) {
  return parsed.dynamic ? parsed.scope + ':' + encodeURIComponent(parsed.svg) : '';
};
