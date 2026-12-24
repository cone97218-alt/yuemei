(function (root, factory) {
  if (typeof module === "object" && module.exports) module.exports = factory(require("./jszip.js"));
  else root.ThemeConverter = factory(root.JSZip);
})(typeof globalThis !== "undefined" ? globalThis : this, function (JSZip) {
  "use strict";
  if (!JSZip) throw new Error("缺少 JSZip，无法读取主题包。");

  var decoder = new TextDecoder("utf-8");
  var encoder = new TextEncoder();
  var RED_HEADER = new Uint8Array([0x52, 0x45, 0x44, 0x04]);
  var PRIVATE_RED_HEADER = new Uint8Array([0x52, 0x45, 0x44, 0x10]);
  var READINGO_HEADER = encoder.encode("RGSHARE2");
  var READINGO_BUILTIN_KEY = "Readingo.ThemeShare2.BuiltinKey.v1.20260607";
  var READINGO_HKDF_INFO = "theme-share2";
  var ARCHIVE_BG_ROOT = "/storage/emulated/0/Android/data/io.legado.app.Archive/files/bg/";
  var archiveToReedenNav = { bookshelf: "home", search_single: "bookshelf", discovery: "feature", readRecord: "statistics", rss: "notes", my: "settings" };
  var reedenToArchiveNav = { home: "bookshelf", bookshelf: "search_single", feature: "discovery", statistics: "readRecord", notes: "rss", settings: "my" };
  var archiveToMd3Nav = { bookshelf: "home", discovery: "bookshelf", readRecord: "explore", rss: "rss", my: "my" };
  var md3NavConfigKeys = { home: "navIconHome", bookshelf: "navIconBookshelf", explore: "navIconExplore", rss: "navIconRss", my: "navIconMy" };

  function bytesOf(value) {
    if (value instanceof Uint8Array) return value;
    if (value instanceof ArrayBuffer) return new Uint8Array(value);
    if (ArrayBuffer.isView(value)) return new Uint8Array(value.buffer, value.byteOffset, value.byteLength);
    throw new TypeError("不支持的二进制数据类型。");
  }
  async function inputBytes(input) {
    if (input && typeof input.arrayBuffer === "function") return new Uint8Array(await input.arrayBuffer());
    return bytesOf(input);
  }
  function hasHeader(bytes, header) { return bytes.length >= header.length && header.every(function (byte, index) { return bytes[index] === byte; }); }
  function isPrivateReedenBytes(bytes) { return bytes.length > 12 && hasHeader(bytes, PRIVATE_RED_HEADER); }
  function isReedenBytes(bytes) {
    return bytes.length > 8 && hasHeader(bytes, RED_HEADER) && bytes[4] === 0x50 && bytes[5] === 0x4b;
  }
  function isReadingo2Bytes(bytes) {
    return bytes.length > 13 && READINGO_HEADER.every(function (byte, index) { return bytes[index] === byte; });
  }
  function isZipBytes(bytes) { return bytes.length > 4 && bytes[0] === 0x50 && bytes[1] === 0x4b; }
  function normalizePath(path) { return String(path || "").replace(/\\/g, "/").replace(/^\.\//, ""); }
  function dirname(path) { var value = normalizePath(path); var index = value.lastIndexOf("/"); return index < 0 ? "" : value.slice(0, index); }
  function basename(path) { var value = normalizePath(path); return value.slice(value.lastIndexOf("/") + 1); }
  function joinPath() {
    return Array.from(arguments).filter(Boolean).map(function (part) { return normalizePath(part).replace(/^\/+|\/+$/g, ""); }).filter(Boolean).join("/");
  }
  function safeName(value, fallback) {
    var cleaned = String(value || fallback || "转换主题").replace(/[\\/:*?"<>|\u0000-\u001f]/g, " ").replace(/\s+/g, " ").trim();
    return cleaned || fallback || "转换主题";
  }
  function makeId() {
    if (typeof crypto !== "undefined" && crypto.randomUUID) return crypto.randomUUID();
    return "xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx".replace(/[xy]/g, function (char) {
      var random = Math.random() * 16 | 0;
      return (char === "x" ? random : (random & 3) | 8).toString(16);
    });
  }
  function makeReedenId() {
    var bytes = new Uint8Array(16);
    if (typeof crypto !== "undefined" && crypto.getRandomValues) crypto.getRandomValues(bytes);
    else for (var randomIndex = 0; randomIndex < bytes.length; randomIndex += 1) bytes[randomIndex] = Math.floor(Math.random() * 256);
    var timestamp = Date.now();
    for (var index = 5; index >= 0; index -= 1) { bytes[index] = timestamp & 0xff; timestamp = Math.floor(timestamp / 256); }
    bytes[6] = bytes[6] & 0x0f | 0x70;
    bytes[8] = bytes[8] & 0x3f | 0x80;
    var hex = Array.from(bytes, function (byte) { return byte.toString(16).padStart(2, "0"); }).join("");
    return hex.slice(0, 8) + "-" + hex.slice(8, 12) + "-" + hex.slice(12, 16) + "-" + hex.slice(16, 20) + "-" + hex.slice(20);
  }
  function makeAssetId() {
    var bytes = new Uint8Array(16);
    if (typeof crypto !== "undefined" && crypto.getRandomValues) crypto.getRandomValues(bytes);
    else for (var index = 0; index < bytes.length; index += 1) bytes[index] = Math.floor(Math.random() * 256);
    return Array.from(bytes, function (byte) { return byte.toString(16).padStart(2, "0"); }).join("").toUpperCase();
  }
  // Keep precompressed assets intact. A skin often passes through a
  // nested component and a bridge ZIP before reaching its target.
  function generateThemeZip(zip) {
    zip.forEach(function (path, file) {
      if (!file.dir && file.options && /\.(?:zip|png|jpe?g|webp|gif|avif|heic|img|woff2?)$/i.test(path)) {
        file.options.compression = "STORE";
      }
    });
    return zip.generateAsync({ type: "uint8array", compression: "DEFLATE" });
  }
  function jsonText(value) { return JSON.stringify(value, null, 2); }
  function compactJson(value) { return JSON.stringify(value); }
  function findFilePath(zip, matcher) {
    return Object.keys(zip.files).find(function (path) { return !zip.files[path].dir && matcher(normalizePath(path)); }) || null;
  }
  function findByBasename(zip, name) {
    var lower = name.toLowerCase();
    return findFilePath(zip, function (path) { return basename(path).toLowerCase() === lower; });
  }
  // Resolve full paths first. Two skins can each contain a file called
  // paper.png. A bare name is safe only when it identifies one file.
  function resolveLayoutAsset(zip, reference, relativeTo) {
    var raw = normalizePath(reference);
    if (!raw || !basename(raw)) return null;
    var variants = [raw];
    // SAF document URIs store the entire path, including slashes, in one
    // escaped component. Treat the result solely as a name in this ZIP.
    var url = /^(?:content|file):\/\//i.test(raw);
    var decoded = url ? raw.split(/[?#]/, 1)[0] : raw;
    try { decoded = normalizePath(decodeURIComponent(decoded)); } catch (_) {}
    if (url) decoded = decoded.replace(/^.*\/(?:document|tree)\/[^/]*?:/i, "");
    if (decoded && decoded !== raw) variants.push(decoded);
    var candidates = [];
    for (var value of variants) {
      if (relativeTo && !/^([/\\]|[a-z]+:)/i.test(value)) {
        var parts = dirname(relativeTo).split("/").filter(Boolean);
        var valid = true;
        for (var part of value.split("/")) {
          if (part === "..") { if (!parts.length) { valid = false; break; } parts.pop(); }
          else if (part && part !== ".") parts.push(part);
        }
        if (valid) candidates.push(parts.join("/"));
      }
      candidates.push(value.replace(/^\/+/, ""));
    }
    for (var candidate of candidates) if (zip.file(candidate)) return candidate;
    var entries = Object.keys(zip.files).filter(function (entry) {
      return !zip.files[entry].dir && !/(^|\/)__MACOSX\//.test(entry);
    });
    for (var requested of candidates) {
      var lower = requested.toLowerCase();
      var exact = entries.filter(function (entry) { return normalizePath(entry).toLowerCase() === lower; });
      if (exact.length) return exact.length === 1 ? exact[0] : null;
      if (lower.includes("/")) {
        var tails = entries.filter(function (entry) { return normalizePath(entry).toLowerCase().endsWith("/" + lower); });
        if (tails.length) return tails.length === 1 ? tails[0] : null;
      }
    }
    var name = basename(decoded).toLowerCase();
    var matches = entries.filter(function (entry) { return basename(entry).toLowerCase() === name; });
    return matches.length === 1 ? matches[0] : null;
  }
  // Some Reeden versions expect theme.json to be the first ZIP entry.
  function moveZipEntryFirst(zip, name) {
    if (!zip || !zip.files || !zip.files[name]) return;
    var ordered = Object.create(null);
    ordered[name] = zip.files[name];
    Object.keys(zip.files).forEach(function (path) { if (path !== name) ordered[path] = zip.files[path]; });
    zip.files = ordered;
  }
  async function readJson(zip, path) {
    if (!path || !zip.file(path)) throw new Error("主题包中缺少 " + (path || "JSON 配置") + "。");
    return JSON.parse((await zip.file(path).async("string")).replace(/^\uFEFF/, ""));
  }
  async function fileBytes(zip, path) { return path && zip.file(path) ? zip.file(path).async("uint8array") : null; }
  function resolveReadingoPath(zip, requestedPath, configPath) {
    return resolveLayoutAsset(zip, requestedPath, configPath);
  }
  function detectImageExtension(bytes, sourceName) {
    if (bytes && bytes.length >= 12) {
      if (bytes[0] === 0x89 && bytes[1] === 0x50 && bytes[2] === 0x4e && bytes[3] === 0x47) return "png";
      if (bytes[0] === 0xff && bytes[1] === 0xd8) return "jpg";
      if (decoder.decode(bytes.slice(0, 4)) === "RIFF" && decoder.decode(bytes.slice(8, 12)) === "WEBP") return "webp";
      if (bytes[0] === 0x47 && bytes[1] === 0x49 && bytes[2] === 0x46) return "gif";
    }
    var match = String(sourceName || "").toLowerCase().match(/\.([a-z0-9]+)$/);
    return match ? match[1].replace("jpeg", "jpg") : "img";
  }
  function imageMime(extension) {
    if (extension === "jpg") return "image/jpeg";
    if (extension === "svg") return "image/svg+xml";
    return "image/" + (extension || "png");
  }
  function pngCrc32(bytes) {
    var crc = 0xffffffff;
    for (var index = 0; index < bytes.length; index += 1) {
      crc ^= bytes[index];
      for (var bit = 0; bit < 8; bit += 1) crc = (crc >>> 1) ^ ((crc & 1) ? 0xedb88320 : 0);
    }
    return (crc ^ 0xffffffff) >>> 0;
  }
  function pngChunk(type, data) {
    var name = encoder.encode(type), out = new Uint8Array(12 + data.length), view = new DataView(out.buffer);
    view.setUint32(0, data.length, false); out.set(name, 4); out.set(data, 8); view.setUint32(8 + data.length, pngCrc32(out.slice(4, 8 + data.length)), false); return out;
  }
  function pngPaeth(a, b, c) { var p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c); return pa <= pb && pa <= pc ? a : pb <= pc ? b : c; }
  function generateSelectedPngInNode(bytes, accentColor) {
    if (typeof require !== "function") return null;
    var zlib; try { zlib = require("node:zlib"); } catch (error) { return null; }
    try {
      if (bytes.length < 8 || bytes[0] !== 137 || bytes[1] !== 80 || bytes[2] !== 78 || bytes[3] !== 71) return null;
      var chunks = [], offset = 8;
      while (offset + 12 <= bytes.length) { var length = new DataView(bytes.buffer, bytes.byteOffset + offset, 4).getUint32(0, false); var type = decoder.decode(bytes.slice(offset + 4, offset + 8)); var data = bytes.slice(offset + 8, offset + 8 + length); chunks.push({ type: type, data: data }); offset += length + 12; if (type === "IEND") break; }
      var ihdr = chunks.find(function (chunk) { return chunk.type === "IHDR"; });
      if (!ihdr || ihdr.data[8] !== 8 || (ihdr.data[9] !== 2 && ihdr.data[9] !== 6) || ihdr.data[12] !== 0) return null;
      var view = new DataView(ihdr.data.buffer, ihdr.data.byteOffset, ihdr.data.byteLength), width = view.getUint32(0, false), height = view.getUint32(4, false), bpp = ihdr.data[9] === 6 ? 4 : 3;
      var inflated = new Uint8Array(zlib.inflateSync(Buffer.from(chunks.filter(function (chunk) { return chunk.type === "IDAT"; }).reduce(function (all, chunk) { return all.concat(Array.from(chunk.data)); }, []))));
      var pixels = new Uint8Array(width * height * bpp), stride = width * bpp;
      for (var y = 0; y < height; y += 1) { var filter = inflated[y * (stride + 1)], row = y * (stride + 1) + 1;
        for (var x = 0; x < stride; x += 1) { var left = x >= bpp ? pixels[y * stride + x - bpp] : 0, up = y ? pixels[(y - 1) * stride + x] : 0, upperLeft = y && x >= bpp ? pixels[(y - 1) * stride + x - bpp] : 0, value = inflated[row + x];
          if (filter === 1) value = (value + left) & 255; else if (filter === 2) value = (value + up) & 255; else if (filter === 3) value = (value + Math.floor((left + up) / 2)) & 255; else if (filter === 4) value = (value + pngPaeth(left, up, upperLeft)) & 255; else if (filter !== 0) return null; pixels[y * stride + x] = value; }
      }
      var color = String(accentColor || "#315F4C").replace("#", ""); if (color.length === 8) color = color.slice(2); if (color.length !== 6) color = "315F4C";
      var red = parseInt(color.slice(0, 2), 16), green = parseInt(color.slice(2, 4), 16), blue = parseInt(color.slice(4, 6), 16);
      for (var pixel = 0; pixel < pixels.length; pixel += bpp) { var alpha = bpp === 4 ? pixels[pixel + 3] : 255, mix = Math.round(alpha * 0.32); pixels[pixel] = Math.round((pixels[pixel] * (255 - mix) + red * mix) / 255); pixels[pixel + 1] = Math.round((pixels[pixel + 1] * (255 - mix) + green * mix) / 255); pixels[pixel + 2] = Math.round((pixels[pixel + 2] * (255 - mix) + blue * mix) / 255); }
      var raw = new Uint8Array((stride + 1) * height); for (var rowIndex = 0; rowIndex < height; rowIndex += 1) { raw[rowIndex * (stride + 1)] = 0; raw.set(pixels.slice(rowIndex * stride, (rowIndex + 1) * stride), rowIndex * (stride + 1) + 1); }
      var idat = pngChunk("IDAT", new Uint8Array(zlib.deflateSync(Buffer.from(raw)))), output = [new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10])], wrote = false;
      chunks.forEach(function (chunk) { if (chunk.type === "IDAT") { if (!wrote) { output.push(idat); wrote = true; } } else output.push(pngChunk(chunk.type, chunk.data)); });
      return output.reduce(function (all, item) { var next = new Uint8Array(all.length + item.length); next.set(all); next.set(item, all.length); return next; }, new Uint8Array(0));
    } catch (error) { return null; }
  }

  // Archive paints an inline element's background independently on every
  // wrapped line fragment, but paints border images only at the ends of the
  // whole inline element. A single stretched background distorts the caps.
  // Cut a nine-slice frame into real raster tiles so it can be rebuilt from
  // nine background layers on every fragment. PNGs are handled without a DOM
  // as well, which keeps the command-line converters and regression tests on
  // the same code path as the standalone HTML.
  function cropPngToRgbaInNode(bytes, regions, readPixels) {
    if (typeof require !== "function") return null;
    var zlib, Buffer;
    try { zlib = require("node:zlib"); Buffer = require("node:buffer").Buffer; } catch (error) { return null; }
    try {
      if (bytes.length < 33 || bytes[0] !== 137 || bytes[1] !== 80 || bytes[2] !== 78 || bytes[3] !== 71) return null;
      var chunks = [], offset = 8;
      while (offset + 12 <= bytes.length) {
        var length = new DataView(bytes.buffer, bytes.byteOffset + offset, 4).getUint32(0, false);
        var type = decoder.decode(bytes.slice(offset + 4, offset + 8));
        chunks.push({ type: type, data: bytes.slice(offset + 8, offset + 8 + length) });
        offset += length + 12;
        if (type === "IEND") break;
      }
      var ihdr = chunks.find(function (chunk) { return chunk.type === "IHDR"; });
      if (!ihdr || ihdr.data.length < 13) return null;
      var header = new DataView(ihdr.data.buffer, ihdr.data.byteOffset, ihdr.data.byteLength);
      var width = header.getUint32(0, false), height = header.getUint32(4, false);
      var depth = ihdr.data[8], colorType = ihdr.data[9], interlace = ihdr.data[12];
      if (!width || !height || depth !== 8 || interlace !== 0) return null;
      var channels = ({ 0: 1, 2: 3, 3: 1, 4: 2, 6: 4 })[colorType];
      if (!channels) return null;
      var palette = null, transparency = null, idat = [];
      chunks.forEach(function (chunk) {
        if (chunk.type === "PLTE") palette = chunk.data;
        else if (chunk.type === "tRNS") transparency = chunk.data;
        else if (chunk.type === "IDAT") idat.push(Buffer.from(chunk.data.buffer, chunk.data.byteOffset, chunk.data.byteLength));
      });
      if (!idat.length || (colorType === 3 && !palette)) return null;
      if (width*height > 40000000) return null;
      var stride = width * channels;
      var inflated = zlib.inflateSync(Buffer.concat(idat), {maxOutputLength:(stride + 1) * height});
      if (inflated.length < (stride + 1) * height) return null;
      var pixels = new Uint8Array(stride * height), bpp = channels;
      for (var y = 0; y < height; y += 1) {
        var filter = inflated[y * (stride + 1)], source = y * (stride + 1) + 1, target = y * stride;
        for (var x = 0; x < stride; x += 1) {
          var left = x >= bpp ? pixels[target + x - bpp] : 0;
          var up = y ? pixels[target - stride + x] : 0;
          var upperLeft = y && x >= bpp ? pixels[target - stride + x - bpp] : 0;
          var value = inflated[source + x];
          if (filter === 1) value = (value + left) & 255;
          else if (filter === 2) value = (value + up) & 255;
          else if (filter === 3) value = (value + Math.floor((left + up) / 2)) & 255;
          else if (filter === 4) value = (value + pngPaeth(left, up, upperLeft)) & 255;
          else if (filter !== 0) return null;
          pixels[target + x] = value;
        }
      }
      function rgbaAt(pixel) {
        if (colorType === 6) return [pixels[pixel], pixels[pixel + 1], pixels[pixel + 2], pixels[pixel + 3]];
        if (colorType === 2) {
          var r = pixels[pixel], g = pixels[pixel + 1], b = pixels[pixel + 2];
          var clearRgb = transparency && transparency.length >= 6 && r === transparency[1] && g === transparency[3] && b === transparency[5];
          return [r, g, b, clearRgb ? 0 : 255];
        }
        if (colorType === 0) {
          var gray = pixels[pixel];
          var clearGray = transparency && transparency.length >= 2 && gray === transparency[1];
          return [gray, gray, gray, clearGray ? 0 : 255];
        }
        if (colorType === 4) return [pixels[pixel], pixels[pixel], pixels[pixel], pixels[pixel + 1]];
        var index = pixels[pixel];
        return [palette[index * 3] || 0, palette[index * 3 + 1] || 0, palette[index * 3 + 2] || 0,
          transparency && index < transparency.length ? transparency[index] : 255];
      }
      if (readPixels) return readPixels(function(x,y){return rgbaAt(y*stride + x*channels);});
      var pieces = {};
      Object.keys(regions).forEach(function (code) {
        var rect = regions[code], sx = Math.max(0, rect[0]), sy = Math.max(0, rect[1]);
        var sw = Math.max(0, Math.min(width, rect[2]) - sx), sh = Math.max(0, Math.min(height, rect[3]) - sy);
        if (!sw || !sh) return;
        var raw = new Uint8Array((sw * 4 + 1) * sh), visible = false;
        for (var row = 0; row < sh; row += 1) {
          var out = row * (sw * 4 + 1) + 1;
          for (var col = 0; col < sw; col += 1) {
            var rgba = rgbaAt(((sy + row) * width + sx + col) * channels);
            raw[out] = rgba[0]; raw[out + 1] = rgba[1]; raw[out + 2] = rgba[2]; raw[out + 3] = rgba[3];
            if (rgba[3] > 0) visible = true;
            out += 4;
          }
        }
        if (!visible) return;
        var ihdrData = new Uint8Array(13), hv = new DataView(ihdrData.buffer);
        hv.setUint32(0, sw, false); hv.setUint32(4, sh, false); ihdrData[8] = 8; ihdrData[9] = 6;
        var compressed = zlib.deflateSync(Buffer.from(raw.buffer, raw.byteOffset, raw.byteLength));
        var parts = [new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10]), pngChunk("IHDR", ihdrData),
          pngChunk("IDAT", new Uint8Array(compressed.buffer, compressed.byteOffset, compressed.byteLength)), pngChunk("IEND", new Uint8Array(0))];
        var total = parts.reduce(function (sum, part) { return sum + part.length; }, 0), png = new Uint8Array(total), at = 0;
        parts.forEach(function (part) { png.set(part, at); at += part.length; });
        pieces[code] = png;
      });
      return pieces;
    } catch (error) { return null; }
  }

  function nineSliceRegions(width, height, info) {
    function clampAxisPair(start, end, size) {
      if (size <= 1) return [0, 0];
      if (start + end < size) return [start, end];
      var maxSum = size - 1;
      var scaledStart = Math.floor((start * maxSum) / (start + end));
      var scaledEnd = Math.min(end, maxSum - scaledStart);
      if (scaledStart + scaledEnd > maxSum) scaledStart = Math.max(0, maxSum - scaledEnd);
      return [scaledStart, scaledEnd];
    }
    var hPair = clampAxisPair(
      Math.max(0, Math.round((info.npLeft || 0) * width)),
      Math.max(0, Math.round((info.npRight || 0) * width)),
      width
    );
    var vPair = clampAxisPair(
      Math.max(0, Math.round((info.npTop || 0) * height)),
      Math.max(0, Math.round((info.npBottom || 0) * height)),
      height
    );
    var left = hPair[0], right = hPair[1], top = vPair[0], bottom = vPair[1];
    var xs = [0, left, width - right, width], ys = [0, top, height - bottom, height];
    var codes = [["tl",0,0],["tc",0,1],["tr",0,2],["cl",1,0],["cc",1,1],["cr",1,2],["bl",2,0],["bc",2,1],["br",2,2]];
    var regions = {};
    codes.forEach(function (entry) { regions[entry[0]] = [xs[entry[2]], ys[entry[1]], xs[entry[2] + 1], ys[entry[1] + 1]]; });
    if (info.stripCaps && !top && !bottom) {
      regions.cl[2] = Math.min(left, Math.round(width*info.stripCaps[0]));
      regions.cr[0] = width - Math.min(right, Math.round(width*info.stripCaps[1]));
    }
    return regions;
  }

  async function sliceTemplateImage(bytes, extHint, info) {
    if (!bytes || !bytes.length || !info || !info.imgW || !info.imgH) return null;
    var ext = detectImageExtension(bytes, extHint || "slice.png");
    if (ext === "svg" || ext === "gif") return null;
    var regions = nineSliceRegions(info.imgW, info.imgH, info);
    if (typeof document === "undefined" || typeof document.createElement !== "function") return cropPngToRgbaInNode(bytes, regions);
    var drawable = null, objectUrl = null, closeDrawable = false;
    try {
      if (typeof createImageBitmap === "function" && typeof Blob !== "undefined") {
        drawable = await createImageBitmap(new Blob([bytes], { type: imageMime(ext) }));
        closeDrawable = true;
      } else if (typeof Image === "function" && typeof URL !== "undefined" && URL.createObjectURL) {
        objectUrl = URL.createObjectURL(new Blob([bytes], { type: imageMime(ext) }));
        drawable = await new Promise(function (resolve) { var img = new Image(); img.onload = function () { resolve(img); }; img.onerror = function () { resolve(null); }; img.src = objectUrl; });
      }
      if (!drawable) return null;
      // Crop what will actually be embedded. Template compression may have
      // downscaled the source, so the original's dimensions are not the
      // dimensions of the pixels available here.
      var actualW = drawable.naturalWidth || drawable.width || info.imgW;
      var actualH = drawable.naturalHeight || drawable.height || info.imgH;
      regions = nineSliceRegions(actualW, actualH, info);
      var pieces = {};
      for (var key in regions) {
        if (!Object.prototype.hasOwnProperty.call(regions, key)) continue;
        var rect = regions[key], sx = Math.max(0, rect[0]), sy = Math.max(0, rect[1]);
        var sw = Math.max(0, Math.min(actualW, rect[2]) - sx), sh = Math.max(0, Math.min(actualH, rect[3]) - sy);
        if (!sw || !sh) continue;
        var canvas = document.createElement("canvas"); canvas.width = sw; canvas.height = sh;
        var ctx = canvas.getContext("2d", { willReadFrequently: true });
        if (!ctx) return null;
        ctx.drawImage(drawable, sx, sy, sw, sh, 0, 0, sw, sh);
        var data = ctx.getImageData(0, 0, sw, sh).data, visible = false;
        for (var alpha = 3; alpha < data.length; alpha += 4) { if (data[alpha] > 0) { visible = true; break; } }
        if (!visible) { canvas.width = canvas.height = 0; continue; }
        var url = canvas.toDataURL("image/png");
        canvas.width = canvas.height = 0;
        var pieceBytes = base64ToBytes(url.slice(url.indexOf(",") + 1));
        if (pieceBytes && pieceBytes.length) pieces[key] = pieceBytes;
      }
      return pieces;
    } catch (error) { return null; }
    finally {
      if (closeDrawable && drawable && drawable.close) try { drawable.close(); } catch (_) {}
      if (objectUrl && typeof URL !== "undefined" && URL.revokeObjectURL) try { URL.revokeObjectURL(objectUrl); } catch (_) {}
    }
  }

  async function generateSelectedNavbarImage(bytes, accentColor) {
    // RED/Archive packages may only contain the normal icon. MD3 still needs a
    // real selected asset; generate a tinted variant rather than registering
    // the same bitmap twice. When the converter runs without a canvas (for
    // example in a headless Node test), callers can fall back explicitly.
    if (!bytes) return null;
    if (typeof Blob !== "undefined") {
      var detectedExt = detectImageExtension(bytes);
      var mime = detectedExt === "img" ? "image/png" : imageMime(detectedExt);
      var drawable = null, shouldCloseBitmap = false, objectUrl = null;
      try {
        if (typeof createImageBitmap === "function") {
          try {
            drawable = await createImageBitmap(new Blob([bytes], { type: mime }));
            shouldCloseBitmap = true;
          } catch (bitmapError) { drawable = null; }
        }
        if (!drawable && typeof Image === "function" && typeof document !== "undefined" && typeof URL !== "undefined" && typeof URL.createObjectURL === "function") {
          objectUrl = URL.createObjectURL(new Blob([bytes], { type: mime }));
          drawable = await new Promise(function (resolve) {
            var img = new Image();
            img.onload = function () { resolve(img); };
            img.onerror = function () { resolve(null); };
            img.src = objectUrl;
          });
        }
        if (drawable) {
          var width = drawable.width || drawable.naturalWidth || 0;
          var height = drawable.height || drawable.naturalHeight || 0;
          var canvas = null;
          if (width > 0 && height > 0) {
            if (typeof OffscreenCanvas !== "undefined") canvas = new OffscreenCanvas(width, height);
            else if (typeof document !== "undefined") { canvas = document.createElement("canvas"); canvas.width = width; canvas.height = height; }
          }
          if (canvas) {
            var context = canvas.getContext("2d");
            context.clearRect(0, 0, canvas.width, canvas.height);
            context.drawImage(drawable, 0, 0, canvas.width, canvas.height);
            context.globalCompositeOperation = "source-atop";
            context.fillStyle = accentColor || "#315F4C";
            context.globalAlpha = 0.32;
            context.fillRect(0, 0, canvas.width, canvas.height);
            context.globalCompositeOperation = "source-over";
            context.globalAlpha = 1;
            var blob = canvas.convertToBlob ? await canvas.convertToBlob({ type: "image/png" }) : await new Promise(function (resolve) { canvas.toBlob(resolve, "image/png"); });
            if (blob) return new Uint8Array(await blob.arrayBuffer());
          }
        }
      } catch (error) {
        // Fall through to Node PNG fallback below.
      } finally {
        if (shouldCloseBitmap && drawable && drawable.close) drawable.close();
        if (objectUrl && typeof URL !== "undefined" && typeof URL.revokeObjectURL === "function") URL.revokeObjectURL(objectUrl);
      }
    }
    return generateSelectedPngInNode(bytes, accentColor);
  }

  async function normalizeNavbarImage(bytes) {
    if (!bytes || typeof createImageBitmap !== "function" || typeof Blob === "undefined") return bytes;
    try {
      var bitmap = await createImageBitmap(new Blob([bytes], { type: "image/png" }));
      if (bitmap.width === 256 && bitmap.height === 256) { if (bitmap.close) bitmap.close(); return bytes; }
      var canvas;
      if (typeof OffscreenCanvas !== "undefined") canvas = new OffscreenCanvas(256, 256);
      else if (typeof document !== "undefined") { canvas = document.createElement("canvas"); canvas.width = 256; canvas.height = 256; }
      if (!canvas) { if (bitmap.close) bitmap.close(); return bytes; }
      var context = canvas.getContext("2d");
      context.clearRect(0, 0, 256, 256);
      context.imageSmoothingEnabled = true;
      context.imageSmoothingQuality = "high";
      context.drawImage(bitmap, 0, 0, 256, 256);
      if (bitmap.close) bitmap.close();
      var blob = canvas.convertToBlob ? await canvas.convertToBlob({ type: "image/png" }) : await new Promise(function (resolve) { canvas.toBlob(resolve, "image/png"); });
      return blob ? new Uint8Array(await blob.arrayBuffer()) : bytes;
    } catch (error) { return bytes; }
  }
  async function normalizeReadingoReaderBackground(bytes, sourceName) {
    if (!bytes) return { bytes: bytes, extension: detectImageExtension(bytes, sourceName) };
    if (detectImageExtension(bytes, sourceName) === "png") return { bytes: bytes, extension: "png" };
    if (typeof createImageBitmap !== "function" || typeof Blob === "undefined") return { bytes: bytes, extension: detectImageExtension(bytes, sourceName) };
    try {
      var bitmap = await createImageBitmap(new Blob([bytes], { type: imageMime(detectImageExtension(bytes, sourceName)) }));
      var canvas;
      if (typeof OffscreenCanvas !== "undefined") canvas = new OffscreenCanvas(bitmap.width, bitmap.height);
      else if (typeof document !== "undefined") { canvas = document.createElement("canvas"); canvas.width = bitmap.width; canvas.height = bitmap.height; }
      if (!canvas) { if (bitmap.close) bitmap.close(); return { bytes: bytes, extension: detectImageExtension(bytes, sourceName) }; }
      var context = canvas.getContext("2d");
      context.drawImage(bitmap, 0, 0);
      if (bitmap.close) bitmap.close();
      var blob = canvas.convertToBlob ? await canvas.convertToBlob({ type: "image/png" }) : await new Promise(function (resolve) { canvas.toBlob(resolve, "image/png"); });
      return blob ? { bytes: new Uint8Array(await blob.arrayBuffer()), extension: "png" } : { bytes: bytes, extension: detectImageExtension(bytes, sourceName) };
    } catch (error) { return { bytes: bytes, extension: detectImageExtension(bytes, sourceName) }; }
  }
  function stripAlpha(color, fallback) {
    if (typeof color !== "string") return fallback || "#000000";
    var value = color.trim().toUpperCase();
    if (/^#[0-9A-F]{8}$/.test(value)) return "#" + value.slice(3);
    if (/^#[0-9A-F]{6}$/.test(value)) return value;
    return fallback || "#000000";
  }
  function toArgb(color, alpha, fallback) {
    if (typeof color !== "string") return fallback || "#FF000000";
    var value = color.trim().toUpperCase();
    if (/^#[0-9A-F]{8}$/.test(value)) return value;
    if (/^#[0-9A-F]{6}$/.test(value)) return "#" + Math.max(0, Math.min(255, alpha == null ? 255 : alpha)).toString(16).padStart(2, "0").toUpperCase() + value.slice(1);
    return fallback || "#FF000000";
  }
  // Reeden stores the underline tint separately from its opacity. MD3 instead
  // takes a single ARGB string for Color.parseColor, with no opacity preference.
  function underlineArgb(color, opacity) {
    if (typeof color !== "string" || !/^#(?:[0-9a-f]{6}|[0-9a-f]{8})$/i.test(color.trim())) return null;
    var argb = toArgb(color, 255, null);
    var alpha = parseInt(argb.slice(1, 3), 16);
    var percent = Math.max(0, Math.min(100, number(opacity, 100)));
    return "#" + Math.round(alpha * percent / 100).toString(16).padStart(2, "0").toUpperCase() + argb.slice(3);
  }
  function signedColorToHex(value, fallback) {
    var numberValue = Number(value);
    if (!Number.isFinite(numberValue) || numberValue === 0) return fallback || "#000000";
    var hex = (numberValue >>> 0).toString(16).padStart(8, "0").toUpperCase();
    return "#" + hex.slice(2);
  }
  function signedColorToArgb(value, fallback) {
    if (value == null || (typeof value === "string" && !value.trim())) return fallback || "#FF000000";
    var numberValue = Number(value);
    if (!Number.isFinite(numberValue)) return fallback || "#FF000000";
    return "#" + (numberValue >>> 0).toString(16).padStart(8, "0").toUpperCase();
  }
  function readerArgb(value, fallback) {
    return typeof value === "number" ? signedColorToArgb(value, fallback) : toArgb(value, 255, fallback);
  }
  function readerTipColor(config, part, night, fallback, md3) {
    var suffix = night ? "Night" : "";
    var color = config["tip" + part + "Color" + suffix];
    // MD3 uses 0 for "follow the text", including in night mode. A legacy
    // Archive tipColor can still be present in the same exported config.
    if (md3) return color && Number(color) !== 0 ? readerArgb(color, fallback) : fallback;
    if (color == null || color === 0) color = (night && config.tipColorNight !== -1 && config.tipColorNight) || config.tipColor;
    return color ? readerArgb(color, fallback) : fallback;
  }
  function readerCssColor(value, fallback) {
    var argb = readerArgb(value, null);
    if (value == null || (typeof value !== "number" && !/^#(?:[0-9a-f]{6}|[0-9a-f]{8})$/i.test(String(value).trim()))) return fallback;
    return signedIntToCssColor(colorToSignedInt(argb)) || "transparent";
  }
  function rgbaToArgb(color, fallback) {
    var value = String(color || "").trim().toUpperCase();
    if (/^#[0-9A-F]{8}$/.test(value)) return "#" + value.slice(7) + value.slice(1, 7);
    if (/^#[0-9A-F]{6}$/.test(value)) return "#FF" + value.slice(1);
    return fallback || "#FF000000";
  }
  function argbToRgba(color, fallback) {
    var value = toArgb(color, 255, fallback || "#FF000000");
    return "#" + value.slice(3) + value.slice(1, 3);
  }
  function colorToSignedInt(color, fallback) {
    var argb = toArgb(color, 255, fallback || "#FF000000").slice(1);
    var unsigned = parseInt(argb, 16);
    return unsigned > 0x7fffffff ? unsigned - 0x100000000 : unsigned;
  }
  function alphaPercent(color, fallback) {
    return typeof color === "string" && /^#[0-9A-Fa-f]{8}$/.test(color) ? Math.round(parseInt(color.slice(1, 3), 16) / 255 * 100) : (fallback == null ? 100 : fallback);
  }
  function alphaByte(percent) { return Math.round(Math.max(0, Math.min(100, Number(percent) || 0)) / 100 * 255); }
  function brightness(color) {
    var value = stripAlpha(color, "#FFFFFF");
    return (parseInt(value.slice(1, 3), 16) * 299 + parseInt(value.slice(3, 5), 16) * 587 + parseInt(value.slice(5, 7), 16) * 114) / 1000;
  }
  function number(value, fallback) { var result = Number(value); return Number.isFinite(result) ? result : fallback; }
  function parseNested(value) { if (!value) return {}; if (typeof value === "object") return value; try { return JSON.parse(value); } catch (error) { return {}; } }
  // Reeden names, MD3 codes and Archive template fields have different meanings.
  var slotNames = ["Left", "Center", "Right"];
  var mdTokens = {book:"BookName", chapter:"ChapterTitle", time:"Time", time12:"Time", battery:"BatteryPercent",
    batteryNumber:"BatteryPercent", chapterNumber:"ChapterIndex", chapterTotal:"ChapterSize", page:"PageIndex",
    total:"PageSize", remaining:"PageRemaining", bookPercent:"ReadProgress", bookPage:"FullPageIndex", bookTotal:"FullPageSize"};
  var redTokens = Object.create(null);
  Object.keys(mdTokens).forEach(function (key) { redTokens[mdTokens[key]] = key; });
  redTokens.Time = "time";
  var slotToken = /\{\{?([A-Za-z][A-Za-z0-9_]*)\}\}?/g;
  function slotText(value, reverse, warnings) {
    var map = reverse ? redTokens : mdTokens;
    return String(value || "").replace(/\{battery\}\s*\{batteryNumber\}/g, "{batteryNumber}").replace(slotToken, function (literal, key) {
      if (!reverse && key === "percent") {
        if (warnings) warnings.push("MD3 没有章内百分比变量，该位置已改为章内页码。");
        return "{PageIndex}/{PageSize}";
      }
      if (!reverse && key === "time12" && warnings) warnings.push("MD3 时间沿用阅读器的时钟格式。");
      if (Object.prototype.hasOwnProperty.call(map, key)) return "{" + map[key] + "}";
      if (warnings) warnings.push("未识别的页眉页脚变量 " + literal + " 已保留原文。");
      return literal;
    }).replace(/\{(BatteryPercent|ReadProgress|bookPercent|batteryNumber)\}[%％]/g, "{$1}");
  }
  function redSlot(layout, prefix, side) {
    var key = prefix + side;
    var type = layout["statusItemType" + key], text = layout["customTemplate" + key] || "";
    return {type: type || (text ? "custom" : "none"), text: text};
  }
  function nativeSlot(cfg, prefix, side) {
    var key = prefix + (side === "Center" ? "Middle" : side);
    var code = Number(cfg["tip" + key]) || 0;
    var type = ({0:"none",1:"chapterName",2:"time",3:"battery",4:"pageInChapter",5:"pageInBookPercent",
      6:"pageAndTotal",7:"bookName",8:"batteryAndTime",9:"batteryAndTimePercentage",10:"batteryPercentage",11:"chapterRatio",
      12:"chapterName",13:"battery",14:"battery",15:"battery",16:"batteryAndTime",17:"chapterName",18:"custom",
      19:"pageInBook",20:"pageInBookWithPercent"})[code] || "none";
    return {type:type, text:slotText(cfg["customTip" + key], true)};
  }
  var compositeSlots = {pageAndTotal:"{page}/{total}  {bookPercent}", chapterRatio:"{chapterNumber}/{chapterTotal}",
    batteryAndTimePercentage:"{time} {batteryNumber}", batteryPercentage:"{batteryNumber}",
    pageInBookWithRemainingInChapter:"{bookPage}/{bookTotal}  余{remaining}页"};
  function writeNativeSlots(layout, config, md3, warnings) {
    ["Header","Footer"].forEach(function (prefix) {
      slotNames.forEach(function (side) {
        var key = prefix + (side === "Center" ? "Middle" : side);
        var slot = redSlot(layout, prefix, side), type = slot.type, text = slot.text;
        // These exact combinations have a native counterpart. Extra words,
        // punctuation or even different spacing still belong to the user's custom slot.
        if (type === "custom" && text) {
          var equivalent = ["pageAndTotal","chapterRatio","batteryAndTimePercentage","batteryPercentage"]
            .find(function (key) { return text === compositeSlots[key]; });
          if (equivalent) { type = equivalent; text = ""; }
        }
        var code = statusToArchive(type);
        if (md3) {
          if (type === "pageInBook") code = 19;
          if (type === "pageInBookWithPercent") code = 20;
          if (type === "pageInBookWithRemainingInChapter") { code = 18; text = compositeSlots[type]; }
          if (type === "custom") code = text.trim() ? 18 : 0;
          if (/^pageInChapter(?:With)?Percent$/.test(type)) {
            code = 4;
            warnings.push("MD3 以章内页码代替章内百分比。");
          }
          text = slotText(text, false, type === "custom" ? warnings : null);
        } else if (type === "custom" && text.trim()) {
          code = fallbackField(text);
          warnings.push("Archive 普通排版不支持自定义栏位，已保留可用的主要字段。完整组合请选阅读模板。");
        }
        config["tip"+key] = code;
        config["customTip"+key] = text;
      });
    });
  }
  function fallbackField(text) {
    var code = 0;
    String(text).replace(slotToken, function (_, key) {
      code = code || ({book:7,chapter:1,time:2,time12:2,battery:3,batteryNumber:10,page:4,total:4,
        remaining:4,percent:4,bookPercent:5,bookPage:5,bookTotal:5,chapterNumber:11,chapterTotal:11})[key] || 0;
    });
    return code;
  }
  function statusToArchive(value) {
    return ({none:0,chapterName:1,time:2,battery:3,pageInChapter:4,pageInBook:4,totalProgress:5,pageInBookPercent:5,
      pageInBookWithPercent:6,pageAndTotal:6,pageInChapterPercent:4,pageInChapterWithPercent:4,pageInBookWithRemainingInChapter:4,
      bookName:7,batteryAndTime:8,timeAndBattery:8,batteryAndTimePercentage:9,batteryPercentage:10,chapterRatio:11})[value] || 0;
  }
  function writeRedSlots(layout, cfg, physical) {
    ["Header","Footer"].forEach(function (prefix) {
      slotNames.forEach(function (side) {
        var slot = nativeSlot(cfg, prefix, side);
        var visible = physical[prefix.toLowerCase()].visible;
        var custom = compositeSlots[slot.type];
        layout["statusItemType"+prefix+side] = visible ? (custom ? "custom" : slot.type) : "none";
        layout["customTemplate"+prefix+side] = visible ? (custom || slot.text) : "";
      });
    });
    return layout;
  }


  function md5Hex(input) {
    var bytes = bytesOf(input), message = Array.prototype.slice.call(bytes), bitLength = message.length * 8;
    message.push(0x80); while ((message.length % 64) !== 56) message.push(0);
    for (var n = 0; n < 8; n += 1) message.push(n < 4 ? (bitLength >>> (8 * n)) & 0xff : 0);
    var a0 = 0x67452301 | 0, b0 = 0xefcdab89 | 0, c0 = 0x98badcfe | 0, d0 = 0x10325476 | 0;
    var shifts = [7,12,17,22, 5,9,14,20, 4,11,16,23, 6,10,15,21], table = [];
    for (var ti = 0; ti < 64; ti += 1) table[ti] = Math.floor(Math.abs(Math.sin(ti + 1)) * 4294967296) | 0;
    function rol(value, count) { return (value << count) | (value >>> (32 - count)); }
    for (var offset = 0; offset < message.length; offset += 64) {
      var words = [], wi;
      for (wi = 0; wi < 16; wi += 1) { var at = offset + wi * 4; words[wi] = (message[at] | message[at + 1] << 8 | message[at + 2] << 16 | message[at + 3] << 24) | 0; }
      var a = a0, b = b0, c = c0, d = d0;
      for (var i = 0; i < 64; i += 1) {
        var f, g, shift = shifts[(i % 4) + (i < 16 ? 0 : i < 32 ? 4 : i < 48 ? 8 : 12)];
        if (i < 16) { f = (b & c) | (~b & d); g = i; }
        else if (i < 32) { f = (d & b) | (~d & c); g = (5 * i + 1) % 16; }
        else if (i < 48) { f = b ^ c ^ d; g = (3 * i + 5) % 16; }
        else { f = c ^ (b | ~d); g = (7 * i) % 16; }
        var next = d; d = c; c = b; b = (b + rol((a + f + words[g] + table[i]) | 0, shift)) | 0; a = next;
      }
      a0 = (a0 + a) | 0; b0 = (b0 + b) | 0; c0 = (c0 + c) | 0; d0 = (d0 + d) | 0;
    }
    function hexWord(value) { var out = ''; for (var i = 0; i < 4; i += 1) out += ((value >>> (8 * i)) & 0xff).toString(16).padStart(2, '0'); return out; }
    return (hexWord(a0) + hexWord(b0) + hexWord(c0) + hexWord(d0)).toUpperCase();
  }
  // RED 10 keeps the manifest encrypted, but its asset area is plain and can
  // contain more than PNG files.  Keep these hashes synchronous so the same
  // parser works in the browser standalone build and in Node.
  function sha256Hex(input) {
    var bytes = bytesOf(input), words = [], bitLength = bytes.length * 8, index;
    for (index = 0; index < bytes.length; index += 1) words[index >> 2] = (words[index >> 2] || 0) | bytes[index] << (24 - (index % 4) * 8);
    words[index >> 2] = (words[index >> 2] || 0) | 0x80 << (24 - (index % 4) * 8);
    var blockLength = (((bytes.length + 9 + 63) >> 6) << 4), padded = new Array(blockLength).fill(0);
    for (index = 0; index < words.length; index += 1) padded[index] = words[index] | 0;
    padded[blockLength - 2] = Math.floor(bitLength / 0x100000000);
    padded[blockLength - 1] = bitLength >>> 0;
    var constants = [
      0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,
      0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
      0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,
      0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
      0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,
      0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
      0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,
      0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2
    ];
    var hash = [0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19];
    function rotr(value, count) { return (value >>> count) | (value << (32 - count)); }
    for (var offset = 0; offset < blockLength; offset += 16) {
      var schedule = new Array(64), t;
      for (t = 0; t < 16; t += 1) schedule[t] = padded[offset + t] | 0;
      for (t = 16; t < 64; t += 1) {
        var s0 = rotr(schedule[t - 15], 7) ^ rotr(schedule[t - 15], 18) ^ (schedule[t - 15] >>> 3);
        var s1 = rotr(schedule[t - 2], 17) ^ rotr(schedule[t - 2], 19) ^ (schedule[t - 2] >>> 10);
        schedule[t] = (schedule[t - 16] + s0 + schedule[t - 7] + s1) | 0;
      }
      var a = hash[0], b = hash[1], c = hash[2], d = hash[3], e = hash[4], f = hash[5], g = hash[6], h = hash[7];
      for (t = 0; t < 64; t += 1) {
        var bigS1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
        var choose = (e & f) ^ (~e & g);
        var temp1 = (h + bigS1 + choose + constants[t] + schedule[t]) | 0;
        var bigS0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
        var majority = (a & b) ^ (a & c) ^ (b & c);
        var temp2 = (bigS0 + majority) | 0;
        h = g; g = f; f = e; e = (d + temp1) | 0; d = c; c = b; b = a; a = (temp1 + temp2) | 0;
      }
      hash[0] = (hash[0] + a) | 0; hash[1] = (hash[1] + b) | 0; hash[2] = (hash[2] + c) | 0; hash[3] = (hash[3] + d) | 0;
      hash[4] = (hash[4] + e) | 0; hash[5] = (hash[5] + f) | 0; hash[6] = (hash[6] + g) | 0; hash[7] = (hash[7] + h) | 0;
    }
    return hash.map(function (value) { return (value >>> 0).toString(16).padStart(8, "0"); }).join("").toUpperCase();
  }
  function readUint32LE(bytes, offset) { return (bytes[offset] | bytes[offset + 1] << 8 | bytes[offset + 2] << 16 | bytes[offset + 3] << 24) >>> 0; }
  function jpegEnd(bytes, start) {
    // FF D9 is the JPEG EOI marker; FF 00 is byte stuffing and cannot be EOI.
    for (var index = start + 2; index + 1 < bytes.length; index += 1) if (bytes[index] === 0xff && bytes[index + 1] === 0xd9) return index + 2;
    return -1;
  }
  function jpegDimensions(bytes, start, end) {
    var index = start + 2;
    while (index + 8 < end) {
      if (bytes[index] !== 0xff) { index += 1; continue; }
      while (bytes[index] === 0xff) index += 1;
      var marker = bytes[index++];
      if (marker === 0xd8 || marker === 0xd9 || marker === 0x01 || (marker >= 0xd0 && marker <= 0xd7)) continue;
      if (index + 2 > end) break;
      var length = (bytes[index] << 8) | bytes[index + 1];
      if (length < 2 || index + length > end) break;
      if ((marker >= 0xc0 && marker <= 0xc3) || (marker >= 0xc5 && marker <= 0xc7) || (marker >= 0xc9 && marker <= 0xcb) || (marker >= 0xcd && marker <= 0xcf)) {
        return { width: (bytes[index + 5] << 8) | bytes[index + 6], height: (bytes[index + 3] << 8) | bytes[index + 4] };
      }
      index += length;
    }
    return { width: 0, height: 0 };
  }
  function gifEnd(bytes, start) {
    for (var index = start + 6; index < bytes.length; index += 1) if (bytes[index] === 0x3b) return index + 1;
    return -1;
  }
  function imageDimensions(bytes, format, start) {
    if (format === "png" && start + 24 <= bytes.length) return { width: new DataView(bytes.buffer, bytes.byteOffset + start + 16, 4).getUint32(0, false), height: new DataView(bytes.buffer, bytes.byteOffset + start + 20, 4).getUint32(0, false) };
    if (format === "jpg") return jpegDimensions(bytes, start, bytes.length);
    if (format === "gif" && start + 10 <= bytes.length) return { width: bytes[start + 6] | bytes[start + 7] << 8, height: bytes[start + 8] | bytes[start + 9] << 8 };
    if (format === "webp" && start + 30 <= bytes.length) {
      var type = decoder.decode(bytes.subarray(start + 12, start + 16));
      if (type === "VP8X") return { width: 1 + (bytes[start + 24] | bytes[start + 25] << 8 | bytes[start + 26] << 16), height: 1 + (bytes[start + 27] | bytes[start + 28] << 8 | bytes[start + 29] << 16) };
      if (type === "VP8 " && start + 30 <= bytes.length) return { width: (bytes[start + 26] | (bytes[start + 27] << 8)) & 0x3fff, height: (bytes[start + 28] | (bytes[start + 29] << 8)) & 0x3fff };
      if (type === "VP8L" && start + 25 <= bytes.length) {
        var b0 = bytes[start + 21], b1 = bytes[start + 22], b2 = bytes[start + 23], b3 = bytes[start + 24];
        return { width: 1 + (b0 | ((b1 & 0x3f) << 8)), height: 1 + (((b1 >> 6) | (b2 << 2) | ((b3 & 0x0f) << 10))) };
      }
    }
    return { width: 0, height: 0 };
  }
  function webpEnd(bytes, start) {
    if (start + 12 > bytes.length || decoder.decode(bytes.subarray(start, start + 4)) !== "RIFF" || decoder.decode(bytes.subarray(start + 8, start + 12)) !== "WEBP") return -1;
    var size = readUint32LE(bytes, start + 4), end = start + 8 + size;
    return end > start && end <= bytes.length ? end : -1;
  }
  function scanPrivateImages(resources) {
    var images = [];
    for (var cursor = 0; cursor + 12 <= resources.length; cursor += 1) {
      var format = null, end = -1;
      if (resources[cursor] === 0x89 && resources[cursor + 1] === 0x50 && resources[cursor + 2] === 0x4e && resources[cursor + 3] === 0x47) { format = "png"; end = pngEnd(resources, cursor); }
      else if (resources[cursor] === 0xff && resources[cursor + 1] === 0xd8 && resources[cursor + 2] === 0xff) { format = "jpg"; end = jpegEnd(resources, cursor); }
      else if (resources[cursor] === 0x52 && resources[cursor + 1] === 0x49 && resources[cursor + 2] === 0x46 && resources[cursor + 3] === 0x46 && resources[cursor + 8] === 0x57 && resources[cursor + 9] === 0x45 && resources[cursor + 10] === 0x42 && resources[cursor + 11] === 0x50) { format = "webp"; end = webpEnd(resources, cursor); }
      else if (resources[cursor] === 0x47 && resources[cursor + 1] === 0x49 && resources[cursor + 2] === 0x46 && (resources[cursor + 3] === 0x38)) { format = "gif"; end = gifEnd(resources, cursor); }
      if (!format || end <= cursor) continue;
      var image = resources.slice(cursor, end), dimensions = imageDimensions(resources, format, cursor);
      images.push({ offset: cursor, end: end, bytes: image, format: format, extension: format, width: dimensions.width, height: dimensions.height, md5: md5Hex(image), sha256: sha256Hex(image), metadata: [], metadataRanges: [] });
      cursor = end - 1;
    }
    return images;
  }
  function addPrivateAssetIndex(index, resource) {
    var values = [resource.md5, resource.sha256, resource.md5 + "." + resource.extension, resource.sha256 + "." + resource.extension];
    values.forEach(function (value) { if (value) index[String(value).toUpperCase()] = resource; });
  }
  function privateAssetIdKeys(id) {
    var raw = String(id || "").trim().replace(/^['"]|['"]$/g, ""), base = basename(raw), noExtension = base.replace(/\.[a-z0-9]+$/i, ""), values = [raw, base, noExtension];
    return values.concat(values.map(function (value) { return value.toUpperCase(); }));
  }
  function pngEnd(bytes, start) {
    if (start + 8 > bytes.length) return -1;
    var pos = start + 8;
    while (pos + 12 <= bytes.length) {
      var length = new DataView(bytes.buffer, bytes.byteOffset + pos, 4).getUint32(0, false);
      if (length > bytes.length - pos - 12) return -1;
      var type = decoder.decode(bytes.subarray(pos + 4, pos + 8)); pos += 12 + length;
      if (type === 'IEND') return pos;
    }
    return -1;
  }
  function parsePlainJsonObjects(bytes) {
    var found = [];
    for (var start = 0; start < bytes.length; start += 1) {
      if (bytes[start] !== 0x7b || (bytes[start + 1] !== 0x22 && bytes[start + 1] !== 0x0a && bytes[start + 1] !== 0x0d && bytes[start + 1] !== 0x20)) continue;
      var depth = 0, quoted = false, escaped = false;
      for (var end = start; end < Math.min(bytes.length, start + 600000); end += 1) {
        var byte = bytes[end];
        if (quoted) { if (escaped) escaped = false; else if (byte === 0x5c) escaped = true; else if (byte === 0x22) quoted = false; continue; }
        if (byte === 0x22) { quoted = true; continue; }
        if (byte === 0x7b) depth += 1;
        else if (byte === 0x7d) { depth -= 1; if (depth === 0) { try { var value = JSON.parse(decoder.decode(bytes.subarray(start, end + 1))); if (value && typeof value === 'object' && !Array.isArray(value)) { found.push({ start: start, value: value }); start = end; } } catch (error) {} break; } }
      }
    }
    return found;
  }
  function privateAssetById(index, id) {
    var keys = privateAssetIdKeys(id);
    for (var indexOfKey = 0; indexOfKey < keys.length; indexOfKey += 1) if (index[keys[indexOfKey]]) return index[keys[indexOfKey]];
    return null;
  }
  function scanPrivateResources(resources) {
    var images = scanPrivateImages(resources), trailingStart = images.length ? images[images.length - 1].end : 0;
    images.forEach(function (image, index) {
      var nextStart = index + 1 < images.length ? images[index + 1].offset : resources.length;
      var gap = resources.subarray(image.end, nextStart);
      var records = parsePlainJsonObjects(gap);
      image.metadataRanges = records.map(function (record) {
        return { start: image.end + record.start, end: image.end + record.start + jsonText(record.value).length, value: record.value };
      });
      image.metadata = records.map(function (record) { return record.value; });
    });
    return { images: images, trailingJson: parsePlainJsonObjects(resources.subarray(trailingStart)).map(function (entry) { return entry.value; }) };
  }
  function privateImageIsIconLike(image) {
    var ratio = image.width / Math.max(1, image.height);
    return image.width >= 128 && image.height >= 128 && image.width <= 1536 && image.height <= 1536 && ratio >= 0.75 && ratio <= 1.25;
  }
  function choosePrivateNavbarAssets(images) {
    var runs = [], current = [];
    images.forEach(function (image) {
      if (privateImageIsIconLike(image)) current.push(image);
      else if (current.length) { runs.push(current); current = []; }
    });
    if (current.length) runs.push(current);
    runs.sort(function (left, right) { return right.length - left.length; });
    var best = runs[0];
    if (!best || best.length < 12) return null;
    // Reeden stores the six normal icons first and the six selected icons after
    // the pack metadata boundary. Never pair by global image parity.
    var splitAt = 6;
    for (var index = 0; index < Math.min(best.length, 12); index += 1) {
      if (best[index].metadata && best[index].metadata.some(function (value) { return value && value.name && !value.assetId; })) {
        if (index >= 4 && index <= 8) { splitAt = index + 1; break; }
      }
    }
    if (best.length < splitAt + 6) return null;
    return { images: best.slice(0, splitAt + 6), splitAt: splitAt, confidence: best.length === 12 };
  }
  function privateMappingIndex(value, images) {
    if (value === null || value === undefined || value === '' || value === 'auto') return null;
    var index = Number(value);
    return Number.isInteger(index) && index >= 0 && index < images.length ? images[index] : null;
  }
  function removeZipFiles(zip, matcher) {
    Object.keys(zip.files).forEach(function (path) { if (matcher(normalizePath(path))) zip.remove(path); });
  }
  function manualRole(image, roles, role) {
    if (!image) return;
    roles.forEach(function (record) { if (record.role === role || record.role.indexOf(role + '.') === 0) record.role = 'private'; });
    var record = roles[image.__privateIndex];
    if (record) record.role = role + '.manual';
  }
  function applyPrivateManualMapping(zip, theme, schema, splashMeta, images, roles, mapping, context) {
    if (!mapping || !images.length) return;
    images.forEach(function (image, index) { image.__privateIndex = index; });
    var light = context.light || theme.light || {}, navbarId = context.navbarId, coverId = context.coverId, splashId = context.splashId;
    function selected(value) { return privateMappingIndex(value, images); }
    function put(path, image, role) { if (!image) return; zip.file(path, image.bytes); manualRole(image, roles, role); }
    function overridePath(pathPrefix, image, role, fixedPath) {
      removeZipFiles(zip, function (path) { return path.indexOf(pathPrefix) === 0; });
      if (image) put(fixedPath || pathPrefix + image.extension, image, role);
    }
    var lightSource = theme.light || {}, darkSource = theme.dark || {};
    if (Object.prototype.hasOwnProperty.call(mapping, 'lightBackgroundIndex')) overridePath('light/theme_bg.', selected(mapping.lightBackgroundIndex), 'light.themeBackground', 'light/theme_bg.img');
    if (Object.prototype.hasOwnProperty.call(mapping, 'darkBackgroundIndex')) overridePath('dark/theme_bg.', selected(mapping.darkBackgroundIndex), 'dark.themeBackground', 'dark/theme_bg.img');
    if (Object.prototype.hasOwnProperty.call(mapping, 'lightCardBackgroundIndex')) overridePath('light/card_bg.', selected(mapping.lightCardBackgroundIndex), 'light.cardBackground', 'light/card_bg.img');
    if (Object.prototype.hasOwnProperty.call(mapping, 'darkCardBackgroundIndex')) overridePath('dark/card_bg.', selected(mapping.darkCardBackgroundIndex), 'dark.cardBackground', 'dark/card_bg.img');
    var readerIndex = Object.prototype.hasOwnProperty.call(mapping, 'readerBackgroundIndex') ? mapping.readerBackgroundIndex : null;
    [false, true].forEach(function (isNight) {
      var source = isNight ? darkSource : lightSource, mode = modeKey(isNight), indexKey = isNight ? 'darkReaderBackgroundIndex' : 'lightReaderBackgroundIndex';
      var chosenValue = Object.prototype.hasOwnProperty.call(mapping, indexKey) ? mapping[indexKey] : readerIndex;
      if (!Object.prototype.hasOwnProperty.call(mapping, indexKey) && !Object.prototype.hasOwnProperty.call(mapping, 'readerBackgroundIndex')) return;
      if (!source || !source.readerColorSchemaId || !schema) return;
      overridePath('reader_schema/' + source.readerColorSchemaId + '/bg.', selected(chosenValue), mode + '.readerBackground', 'reader_schema/' + source.readerColorSchemaId + '/bg.img');
    });
    if (navbarId && mapping.navbar) {
      var navbarBase = 'navbar_pack/' + navbarId + '/', iconNames = ['home', 'bookshelf', 'feature', 'statistics', 'notes', 'settings'];
      iconNames.forEach(function (name) {
        var choice = mapping.navbar[name] || {};
        if (Object.prototype.hasOwnProperty.call(choice, 'normal')) overridePath(navbarBase + name + '_normal.', selected(choice.normal), 'navbar.' + name + '.normal');
        if (Object.prototype.hasOwnProperty.call(choice, 'selected')) overridePath(navbarBase + name + '_selected.', selected(choice.selected), 'navbar.' + name + '.selected');
      });
    }
    if (coverId && Object.prototype.hasOwnProperty.call(mapping, 'coverIndices')) {
      var coverBase = 'cover_gallery/' + coverId + '/';
      removeZipFiles(zip, function (path) { return path.indexOf(coverBase + 'cover_') === 0; });
      var seen = Object.create(null), coverIndices = Array.isArray(mapping.coverIndices) ? mapping.coverIndices : [];
      coverIndices.forEach(function (value, position) {
        var image = selected(value), key = image ? image.md5 : null;
        if (!image || seen[key]) return;
        seen[key] = true;
        var number = String(position + 1).padStart(2, '0');
        put(coverBase + 'cover_' + number + '.' + image.extension, image, 'cover.' + number);
      });
    }
    if (splashId && Object.prototype.hasOwnProperty.call(mapping, 'splashIndex')) {
      var splashBase = 'custom_splash/' + splashId + '/', splash = selected(mapping.splashIndex);
      removeZipFiles(zip, function (path) { return path.indexOf(splashBase + 'asset.') === 0; });
      if (splash) {
        var metaPath = splashBase + 'meta.json', meta = splashMeta ? Object.assign({}, splashMeta) : {};
        meta.assetId = String(meta.assetId || makeAssetId()).replace(/\.[a-z0-9]+$/i, '') + '.' + splash.extension;
        zip.file(splashBase + 'asset.' + splash.extension, splash.bytes);
        zip.file(metaPath, jsonText(meta));
        manualRole(splash, roles, 'splash');
      }
    }
  }

  async function loadPrivateReeden(input, options) {
    var bytes = await inputBytes(input);
    if (!isPrivateReedenBytes(bytes)) throw new Error('Unsupported RED 10 private theme package.');
    var headerLength = new DataView(bytes.buffer, bytes.byteOffset + 4, 4).getUint32(0, false), headerStart = 8, headerEnd = headerStart + headerLength;
    if (headerEnd > bytes.length) throw new Error('Invalid RED 10 header length.');
    var privateHeader = JSON.parse(decoder.decode(bytes.subarray(headerStart, headerEnd))), resourceStart = headerEnd + Number(privateHeader.manifestLength || 0);
    if (resourceStart >= bytes.length) throw new Error('RED 10 contains no extractable plain assets.');
    var resources = bytes.subarray(resourceStart), resourceScan = scanPrivateResources(resources), images = resourceScan.images, imageIndex = Object.create(null);
    images.forEach(function (image) { addPrivateAssetIndex(imageIndex, image); });
    var candidates = resourceScan.trailingJson.concat(images.reduce(function (all, image) { return all.concat(image.metadata || []); }, []));
    var theme = candidates.find(function (value) { return value && value.light && value.dark && (value.name || value.light.primaryColor); }) || candidates.find(function (value) { return value && value.light && (value.name || value.light.primaryColor); });
    if (!theme) throw new Error('RED 10 contains no readable plain theme JSON.');
    var schemas = candidates.filter(function (value) { return value && value.layoutConfig && value.backgroundImageUrl; }), schema = schemas[0] || null;
    var splashMeta = candidates.find(function (value) { return value && value.assetId && value.assetType === 'image' && (value.exitStrategy || value.fixedDurationMs != null); }) || null;
    var zip = new JSZip(), warnings = [], roles = images.map(function (image, index) { return { index: index, offset: image.offset, md5: image.md5, sha256: image.sha256, extension: image.extension, width: image.width, height: image.height, role: 'unmatched', metadata: image.metadata || [] }; });
    zip.file('theme.json', jsonText(theme));
    function setRole(image, role) {
      if (!image) return null;
      var record = roles[images.indexOf(image)];
      if (record && (record.role === 'unmatched' || record.role === 'cover' || role === 'splash')) record.role = role;
      return image;
    }
    function findImage(id) { return privateAssetById(imageIndex, id); }
    function putImage(path, id, role) {
      var image = findImage(id);
      if (image) { zip.file(path, image.bytes); setRole(image, role || 'referenced'); }
      return image;
    }
    [false, true].forEach(function (isNight) {
      var mode = modeKey(isNight), source = theme[mode]; if (!source) return;
      putImage(mode + '/theme_bg.img', source.backgroundImage, mode + '.themeBackground');
      putImage(mode + '/card_bg.img', source.cardBackgroundImage, mode + '.cardBackground');
      var readerSchema = schema;
      if (source.readerColorSchemaId && readerSchema) {
        var base = 'reader_schema/' + source.readerColorSchemaId;
        zip.file(base + '/schema.json', jsonText(readerSchema));
        putImage(base + '/bg.img', readerSchema.backgroundImageUrl, mode + '.readerBackground');
      }
    });
    var light = theme.light || {}, navbarId = light.navbarPackId, navbarMapping = navbarId ? choosePrivateNavbarAssets(images) : null, iconNames = ['home', 'bookshelf', 'feature', 'statistics', 'notes', 'settings'];
    if (navbarId) {
      var navbarBase = 'navbar_pack/' + navbarId;
      zip.file(navbarBase + '/meta.json', jsonText({ name: theme.name || 'Reeden Navigation', id: navbarId }));
      if (navbarMapping) {
        iconNames.forEach(function (name, index) {
          var normal = navbarMapping.images[index], selected = navbarMapping.images[navbarMapping.splitAt + index];
          if (normal) { zip.file(navbarBase + '/' + name + '_normal.' + normal.extension, normal.bytes); setRole(normal, 'navbar.' + name + '.normal'); }
          if (selected) { zip.file(navbarBase + '/' + name + '_selected.' + selected.extension, selected.bytes); setRole(selected, 'navbar.' + name + '.selected'); }
        });
        if (!navbarMapping.confidence) warnings.push('\u5bfc\u822a\u680f\u8d44\u6e90\u5df2\u6309\u8fde\u7eed\u8d44\u6e90\u7ec4\u6062\u590d\uff0c\u4f46\u8be5\u52a0\u5bc6\u5305\u7684\u8d44\u6e90\u6570\u91cf\u4e0d\u662f\u6807\u51c6 6+6\uff0c\u8bf7\u5728\u624b\u673a\u7aef\u68c0\u67e5\u56fe\u6807\u987a\u5e8f\u3002');
      } else warnings.push('\u52a0\u5bc6\u4e3b\u9898\u58f0\u660e\u4e86\u5bfc\u822a\u680f\u8d44\u6e90\uff0c\u4f46\u660e\u6587\u8d44\u6e90\u533a\u6ca1\u6709\u627e\u5230\u5b8c\u6574\u7684 6 \u4e2a\u666e\u901a\u56fe\u6807 + 6 \u4e2a\u9009\u4e2d\u56fe\u6807\uff1b\u5df2\u4fdd\u7559\u539f\u59cb\u56fe\u7247\u5230 private_assets\uff0c\u672a\u8fdb\u884c\u5c3a\u5bf8\u731c\u6d4b\u3002');
    }
    var coverId = light.coverGalleryId;
    if (coverId) {
      var coverBase = 'cover_gallery/' + coverId, used = Object.create(null);
      function markUsed(image) { if (image) { used[image.md5] = true; used[image.sha256] = true; } }
      roles.forEach(function (record) { if (record.role.indexOf('navbar.') === 0) markUsed(images[record.index]); });
      [false, true].forEach(function (isNight) { var source = theme[modeKey(isNight)] || {}; [source.backgroundImage, source.cardBackgroundImage].forEach(function (id) { markUsed(findImage(id)); setRole(findImage(id), modeKey(isNight) + '.referenced'); }); });
      if (schema && schema.backgroundImageUrl) { var readerImage = findImage(schema.backgroundImageUrl); markUsed(readerImage); setRole(readerImage, 'reader.referenced'); }
      if (splashMeta && splashMeta.assetId) { var splashImage = findImage(splashMeta.assetId); markUsed(splashImage); setRole(splashImage, 'splash.referenced'); }
      // Every remaining image is a gallery member. The private manifest can use
      // by-position ordering and non-standard aspect ratios, so dimension filters
      // are intentionally forbidden here.
      var covers = images.filter(function (item) { return !used[item.md5] && !used[item.sha256]; });
      zip.file(coverBase + '/meta.json', jsonText({ name: theme.name || 'Reeden Cover Gallery', id: coverId }));
      covers.forEach(function (item, index) { zip.file(coverBase + '/cover_' + String(index + 1).padStart(2, '0') + '.' + item.extension, item.bytes); setRole(item, 'cover.' + String(index + 1).padStart(2, '0')); });
      if (!covers.length) warnings.push('\u52a0\u5bc6\u4e3b\u9898\u58f0\u660e\u4e86\u5c01\u9762\u56fe\u5e93\uff0c\u4f46\u6ca1\u6709\u627e\u5230\u53ef\u5bf9\u5e94\u7684\u56fe\u7247\u8d44\u6e90\u3002');
    }
    var splashId = light.customSplashId, splash = splashMeta ? privateAssetById(imageIndex, splashMeta.assetId) : null;
    if (splashId && splash) {
      var splashBase = 'custom_splash/' + splashId, splashExtension = splash.extension, meta = Object.assign({}, splashMeta);
      setRole(splash, 'splash');
      meta.assetId = String(meta.assetId).replace(/\.[a-z0-9]+$/i, '') + '.' + splashExtension;
      zip.file(splashBase + '/asset.' + splashExtension, splash.bytes);
      zip.file(splashBase + '/meta.json', jsonText(meta));
    } else if (splashId) warnings.push('\u52a0\u5bc6\u4e3b\u9898\u58f0\u660e\u4e86\u542f\u52a8\u56fe\uff0c\u4f46\u6ca1\u6709\u627e\u5230\u4e0e\u660e\u6587 assetId \u7cbe\u786e\u5339\u914d\u7684\u56fe\u7247\uff1b\u5df2\u7981\u6b62\u6309\u5c3a\u5bf8\u731c\u6d4b\u542f\u52a8\u56fe\u3002');
    roles.forEach(function (record) { if (record.role === 'unmatched') record.role = 'private'; });
    // Keep every image, including resources whose private manifest relation is not
    // decryptable yet. This makes the conversion lossless instead of silently
    // fabricating a different theme.
    images.forEach(function (image) {
      var path = 'private_assets/' + String(image.offset).padStart(8, '0') + '_' + image.md5 + '.' + image.extension;
      zip.file(path, image.bytes);
    });
    applyPrivateManualMapping(zip, theme, schema, splashMeta, images, roles, options && options.privateMapping, {
      light: light, navbarId: navbarId, coverId: coverId, splashId: splashId
    });
    zip.file('private_assets/index.json', jsonText({ format: 'reeden-private-resource-map-v1', source: { containerMode: privateHeader.containerMode || null, algorithm: privateHeader.algorithm || null }, assets: roles }));
    return { bytes: bytes, zip: zip, themePath: 'theme.json', theme: theme, privateHeader: privateHeader, privateFormat: true, warnings: warnings, resourceMap: roles, privateAssets: images.map(function (image, index) { return Object.assign({}, roles[index], { bytes: image.bytes, mime: imageMime(image.extension) }); }), extractedImageCount: images.length, extractedPngCount: images.filter(function (item) { return item.format === 'png'; }).length, extractedJpegCount: images.filter(function (item) { return item.format === 'jpg'; }).length };
  }
  async function extractPrivateReedenAssets(input) {
    var bytes = await inputBytes(input);
    if (!isPrivateReedenBytes(bytes)) throw new Error("不是 RED 10 加密主题包。");
    var headerLength = new DataView(bytes.buffer, bytes.byteOffset + 4, 4).getUint32(0, false);
    var headerStart = 8, headerEnd = headerStart + headerLength;
    if (headerEnd > bytes.length) throw new Error("RED 10 头部长度无效。");
    var privateHeader;
    try { privateHeader = JSON.parse(decoder.decode(bytes.subarray(headerStart, headerEnd))); }
    catch (error) { throw new Error("RED 10 头部 JSON 无法解析。"); }
    var resourceStart = headerEnd + Number(privateHeader.manifestLength || 0);
    if (!Number.isSafeInteger(resourceStart) || resourceStart >= bytes.length) throw new Error("RED 10 不包含可提取的资源区。");
    var scan = scanPrivateResources(bytes.subarray(resourceStart));
    return {
      bytes: bytes, headerStart: headerStart, headerEnd: headerEnd, resourceStart: resourceStart,
      privateHeader: privateHeader, images: scan.images.map(function (image) {
        return Object.assign({}, image, { absoluteOffset: resourceStart + image.offset, absoluteEnd: resourceStart + image.end });
      }), trailingJson: scan.trailingJson
    };
  }

  async function openEncryptedTheme(bytes, value) {
    if (typeof crypto === "undefined" || !crypto.subtle) throw new Error("请使用支持 Web Crypto 的本地浏览器或安全连接。");
    var raw = String(value).trim();
    var keyBytes;
    if (/^[a-f0-9]{64}$/i.test(raw)) keyBytes = Uint8Array.from(raw.match(/../g), function (pair) { return parseInt(pair, 16); });
    else if (/^[A-Za-z0-9+/]{43}=$/.test(raw)) keyBytes = base64ToBytes(raw);
    else throw new Error("RED 密钥需要 64 位 Hex 或 32 字节的 Base64。");
    var offset = 8 + new DataView(bytes.buffer, bytes.byteOffset, 8).getUint32(4);
    if (offset > bytes.length || offset > 65544) throw new Error("RED 文件头损坏。");
    var h = JSON.parse(decoder.decode(bytes.subarray(8, offset)));
    if (h.version !== 2 || h.algorithm !== "aes-256-gcm-manifest" || h.resourceType !== "themeBundle" ||
        h.payloadType !== "directory" || h.assetMode !== "plain-sequential") throw new Error("仅支持 RED 10 v2 主题包，请勿选择单独的规则文件。");
    var start = offset + h.manifestLength;
    if (!Number.isSafeInteger(h.manifestLength) || h.manifestLength < 16 || start > bytes.length ||
        h.manifestLength > 8388608 || !/^[A-Za-z0-9+/]{16}$/.test(h.manifestNonce)) throw new Error("RED 清单长度或随机数无效。");
    var key = await crypto.subtle.importKey("raw", keyBytes, "AES-GCM", false, ["decrypt"]);
    var plain;
    try {
      plain = await crypto.subtle.decrypt({ name: "AES-GCM", iv: base64ToBytes(h.manifestNonce) }, key, bytes.subarray(offset, start));
    } catch (error) { throw new Error("RED 解密失败，请检查密钥和文件完整性。"); }
    var manifest = JSON.parse(decoder.decode(plain));
    if (manifest.version !== 2 || manifest.payloadKind !== "directory" || !Array.isArray(manifest.entries) ||
        manifest.entries.length > 20000) throw new Error("RED 资源清单无效。");
    var zip = new JSZip(), seen = new Set(), cursor = 0;
    var entries = manifest.entries.slice().sort(function (a, b) { return a.offset - b.offset || a.length - b.length; });
    for (var entry of entries) {
      var path = entry.path;
      if (typeof path !== "string" || /[\\:\x00-\x1f]/.test(path) || path.split("/").some(function (part) {
        return !part || part === ".." || part === "." || part === "__proto__";
      }) || seen.has(path) || entry.offset !== cursor || !Number.isSafeInteger(entry.length) || entry.length < 0 ||
          entry.length > bytes.length - start - cursor) throw new Error("RED 资源路径或范围无效。");
      var data = bytes.subarray(start + cursor, start + cursor + entry.length);
      var hash = new Uint8Array(await crypto.subtle.digest("SHA-256", data));
      var digest = Array.from(hash, function (v) { return v.toString(16).padStart(2, "0"); }).join("");
      if (digest !== entry.sha256) throw new Error("RED 资源完整性校验失败。");
      seen.add(path);
      cursor += entry.length;
      zip.file(path, data, { createFolders: false });
    }
    if (!seen.has("theme.json")) throw new Error("RED 主题资源不完整。");
    var trailer = bytes.subarray(start + cursor);
    if (trailer.length) {
      if (trailer.length < 52 || decoder.decode(trailer.subarray(0, 16)) !== "THEMESHARE-WM-V1" ||
          new DataView(trailer.buffer, trailer.byteOffset).getUint32(16) !== trailer.length - 52)
        throw new Error("RED 尾部标记无效。");
      var checksum = new Uint8Array(await crypto.subtle.digest("SHA-256", trailer.subarray(20, -32)));
      if (!checksum.every(function (v, i) { return v === trailer[trailer.length - 32 + i]; }))
        throw new Error("RED 水印校验失败。");
    }
    return { bytes: bytes, zip: zip, themePath: "theme.json", theme: await readJson(zip, "theme.json"), privateFormat: false, trailer: trailer };
  }

  // One authenticated manifest per conversion, including the intermediate Archive pass.
  var verifiedThemes = new WeakSet();
  var WM_MAGIC = [0x54,0x48,0x45,0x4d,0x45,0x53,0x48,0x41,0x52,0x45,0x2d,0x57,0x4d,0x2d,0x56,0x31];
  function extractWatermarkTrailer(bytes) {
    if (!bytes || bytes.length < 52) return new Uint8Array(0);
    var searchFrom = Math.max(0, bytes.length - 4096);
    var maxStart = bytes.length - 52;
    for (var pos = maxStart; pos >= searchFrom; pos -= 1) {
      var matched = true;
      for (var k = 0; k < WM_MAGIC.length; k += 1) {
        if (bytes[pos + k] !== WM_MAGIC[k]) { matched = false; break; }
      }
      if (!matched) continue;
      var len = new DataView(bytes.buffer, bytes.byteOffset + pos + 16, 4).getUint32(0, false);
      if (pos + 20 + len + 32 !== bytes.length) continue;
      var actualHex = sha256Hex(bytes.subarray(pos + 20, pos + 20 + len)).toLowerCase();
      var expectedHex = Array.from(bytes.subarray(pos + 20 + len), function (b) { return b.toString(16).padStart(2, "0"); }).join("");
      if (actualHex === expectedHex) return bytes.subarray(pos);
    }
    return new Uint8Array(0);
  }
  function withRedKey(convert) {
    return async function (input, options) {
      if (!options || !options.redKey) {
        var inputTrailer = new Uint8Array(0);
        if (!verifiedThemes.has(input)) {
          var rawBytes = await inputBytes(input);
          if (isReedenBytes(rawBytes) && !isPrivateReedenBytes(rawBytes)) {
            inputTrailer = extractWatermarkTrailer(rawBytes);
          }
          input = rawBytes;
        }
        var out = await convert(input, options);
        if (inputTrailer.length && convert !== convertReedenToReadingo && out && Array.isArray(out.files)) {
          out.files.forEach(function (file) {
            var marked = new Uint8Array(file.bytes.length + inputTrailer.length);
            marked.set(file.bytes);
            marked.set(inputTrailer, file.bytes.length);
            file.bytes = marked;
          });
        }
        return out;
      }
      if (typeof crypto === "undefined" || !crypto.subtle)
        throw new Error("当前环境不支持 Web Crypto，无法使用 redKey 解密。");
      var bytes = await inputBytes(input);
      var local = Object.assign({}, options);
      delete local.redKey;
      if (!isPrivateReedenBytes(bytes)) return convert(bytes, local);
      var parsed = await openEncryptedTheme(bytes, options.redKey);
      verifiedThemes.add(parsed);
      var result = await convert(parsed, local);
      if (parsed.trailer.length && convert !== convertReedenToReadingo) {
        result.files.forEach(function (file) {
          var marked = new Uint8Array(file.bytes.length + parsed.trailer.length);
          marked.set(file.bytes);
          marked.set(parsed.trailer, file.bytes.length);
          file.bytes = marked;
        });
      }
      return result;
    };
  }
  async function loadReeden(input, options) {
    if (verifiedThemes.has(input)) return input;
    var bytes = await inputBytes(input);
    if (isPrivateReedenBytes(bytes)) return loadPrivateReeden(bytes, options);
    if (!isReedenBytes(bytes)) throw new Error('Invalid Reeden .red theme package.');
    var trailer = extractWatermarkTrailer(bytes);
    var zipSlice = trailer.length ? bytes.slice(4, bytes.length - trailer.length) : bytes.slice(4);
    var zip = await JSZip.loadAsync(zipSlice);
    var themePath = findByBasename(zip, 'theme.json');
    return { bytes: bytes, zip: zip, themePath: themePath, theme: await readJson(zip, themePath), privateFormat: false, trailer: trailer };
  }
  function decodeBase64Safe(value) {
    if (!value) return null;
    var cleaned = String(value).replace(/^data:[^;,]+;base64,/i, "").replace(/\s+/g, "");
    if (!cleaned) return null;
    try {
      if (typeof Buffer === "function") return new Uint8Array(Buffer.from(cleaned, "base64"));
      if (typeof atob === "function") return base64ToBytes(cleaned);
    } catch (error) { return null; }
    return null;
  }
  async function gunzipBytes(bytes) {
    if (!bytes || !bytes.length) return null;
    if (bytes.length < 2 || bytes[0] !== 0x1f || bytes[1] !== 0x8b) return bytes;
    if (typeof require === "function") {
      try {
        var zlib = require("node:zlib");
        if (zlib && typeof zlib.gunzipSync === "function") return new Uint8Array(zlib.gunzipSync(bytes));
      } catch (error) {
        try {
          var zlibLegacy = require("zlib");
          if (zlibLegacy && typeof zlibLegacy.gunzipSync === "function") return new Uint8Array(zlibLegacy.gunzipSync(bytes));
        } catch (innerError) {}
      }
    }
    if (typeof DecompressionStream === "function" && typeof Response === "function") {
      try {
        var stream;
        if (typeof Blob !== "undefined") stream = new Blob([bytes]).stream().pipeThrough(new DecompressionStream("gzip"));
        else if (typeof ReadableStream === "function") {
          stream = new ReadableStream({ start: function (controller) { controller.enqueue(bytes); controller.close(); } }).pipeThrough(new DecompressionStream("gzip"));
        }
        if (stream) return new Uint8Array(await new Response(stream).arrayBuffer());
      } catch (error) {}
    }
    return null;
  }
  async function gzipBytes(bytes) {
    if (!bytes || !bytes.length) return bytes || null;
    if (bytes.length >= 2 && bytes[0] === 0x1f && bytes[1] === 0x8b) return bytes;
    if (typeof require === "function") {
      try {
        var zlib = require("node:zlib");
        if (zlib && typeof zlib.gzipSync === "function") return new Uint8Array(zlib.gzipSync(bytes));
      } catch (error) {
        try {
          var zlibLegacy = require("zlib");
          if (zlibLegacy && typeof zlibLegacy.gzipSync === "function") return new Uint8Array(zlibLegacy.gzipSync(bytes));
        } catch (innerError) {}
      }
    }
    if (typeof CompressionStream === "function" && typeof Response === "function") {
      try {
        var stream;
        if (typeof Blob !== "undefined") stream = new Blob([bytes]).stream().pipeThrough(new CompressionStream("gzip"));
        else if (typeof ReadableStream === "function") {
          stream = new ReadableStream({ start: function (controller) { controller.enqueue(bytes); controller.close(); } }).pipeThrough(new CompressionStream("gzip"));
        }
        if (stream) return new Uint8Array(await new Response(stream).arrayBuffer());
      } catch (error) {}
    }
    return bytes;
  }
  function splitCssDeclarations(cssText) {
    var source = String(cssText || ""), parts = [], current = "", quote = "", parenDepth = 0;
    for (var i = 0; i < source.length; i += 1) {
      var ch = source[i];
      if (quote) {
        current += ch;
        if (ch === "\\") { if (i + 1 < source.length) current += source[++i]; continue; }
        if (ch === quote) quote = "";
        continue;
      }
      if (ch === "/" && i + 1 < source.length && source[i + 1] === "*") {
        var commentEnd = source.indexOf("*/", i + 2);
        if (commentEnd < 0) break;
        i = commentEnd + 1;
        current += " ";
        continue;
      }
      if (ch === "\"" || ch === "'") { quote = ch; current += ch; continue; }
      if (ch === "(") { parenDepth += 1; current += ch; continue; }
      if (ch === ")" && parenDepth > 0) { parenDepth -= 1; current += ch; continue; }
      if (ch === ";" && parenDepth === 0) {
        if (current.trim()) parts.push(current.trim());
        current = "";
        continue;
      }
      current += ch;
    }
    if (current.trim()) parts.push(current.trim());
    return parts;
  }
  function splitCssTokens(value) {
    var source = String(value || "").trim(), tokens = [], current = "", quote = "", parenDepth = 0;
    for (var i = 0; i < source.length; i += 1) {
      var ch = source[i];
      if (quote) {
        current += ch;
        if (ch === "\\") { if (i + 1 < source.length) current += source[++i]; continue; }
        if (ch === quote) quote = "";
        continue;
      }
      if (ch === "\"" || ch === "'") { quote = ch; current += ch; continue; }
      if (ch === "(") { parenDepth += 1; current += ch; continue; }
      if (ch === ")" && parenDepth > 0) { parenDepth -= 1; current += ch; continue; }
      if (/\s/.test(ch) && parenDepth === 0) {
        if (current) { tokens.push(current); current = ""; }
        continue;
      }
      current += ch;
    }
    if (current) tokens.push(current);
    return tokens;
  }
  function splitTopLevelCommas(value) {
    var source = String(value || ""), parts = [], current = "", quote = "", parenDepth = 0;
    for (var i = 0; i < source.length; i += 1) {
      var ch = source[i];
      if (quote) {
        current += ch;
        if (ch === "\\") { if (i + 1 < source.length) current += source[++i]; continue; }
        if (ch === quote) quote = "";
        continue;
      }
      if (ch === "\"" || ch === "'") { quote = ch; current += ch; continue; }
      if (ch === "(") { parenDepth += 1; current += ch; continue; }
      if (ch === ")" && parenDepth > 0) { parenDepth -= 1; current += ch; continue; }
      if (ch === "," && parenDepth === 0) {
        parts.push(current.trim());
        current = "";
        continue;
      }
      current += ch;
    }
    parts.push(current.trim());
    return parts;
  }
  function matchOuterParen(str, prefixRegex) {
    var m = str.match(prefixRegex);
    if (!m) return null;
    var depth = 0, quote = "";
    for (var i = m[0].length - 1; i < str.length; i += 1) {
      var ch = str[i];
      if (quote) { if (ch === "\\") { i += 1; continue; } if (ch === quote) quote = ""; continue; }
      if (ch === "\"" || ch === "'") { quote = ch; continue; }
      if (ch === "(") depth += 1;
      else if (ch === ")") {
        depth -= 1;
        if (depth === 0) return i === str.length - 1 ? str.slice(m[0].length, i) : null;
      }
    }
    return null;
  }
  function unwrapCssVar(value) {
    var cur = String(value || "").trim(), guard = 0;
    while (guard < 8) {
      var inner = matchOuterParen(cur, /^var\(/i);
      if (inner == null) break;
      guard += 1;
      var parts = splitTopLevelCommas(inner);
      cur = parts.length >= 2 ? parts.slice(1).join(", ").trim() : "";
    }
    return cur;
  }
  function parseReedenCss(cssText) {
    var map = Object.create(null);
    var decls = splitCssDeclarations(cssText);
    for (var i = 0; i < decls.length; i += 1) {
      var colon = decls[i].indexOf(":");
      if (colon < 1) continue;
      var prop = decls[i].slice(0, colon).trim().toLowerCase();
      var val = decls[i].slice(colon + 1).replace(/\s*!important\s*$/i, "").trim();
      if (prop && val) map[prop] = val;
    }
    function expandBox(prefix) {
      if (!map[prefix]) return;
      var tokens = splitCssTokens(map[prefix]);
      if (!tokens.length) return;
      var top = tokens[0], right = tokens.length > 1 ? tokens[1] : top;
      var bottom = tokens.length > 2 ? tokens[2] : top, left = tokens.length > 3 ? tokens[3] : right;
      if (map[prefix + "-top"] == null) map[prefix + "-top"] = top;
      if (map[prefix + "-right"] == null) map[prefix + "-right"] = right;
      if (map[prefix + "-bottom"] == null) map[prefix + "-bottom"] = bottom;
      if (map[prefix + "-left"] == null) map[prefix + "-left"] = left;
    }
    expandBox("padding");
    expandBox("margin");
    if (map["text-decoration"]) {
      var tdTokens = splitCssTokens(map["text-decoration"]);
      for (var t = 0; t < tdTokens.length; t += 1) {
        var tok = tdTokens[t], lower = tok.toLowerCase();
        if (/^(none|underline|overline|line-through)$/.test(lower)) { if (!map["text-decoration-line"]) map["text-decoration-line"] = lower; }
        else if (/^(solid|double|dotted|dashed|wavy)$/.test(lower)) { if (!map["text-decoration-style"]) map["text-decoration-style"] = lower; }
        else if (/^(?:auto|from-font|[\d.]+(?:em|rem|px|%|dp|sp))$/i.test(tok)) { if (!map["text-decoration-thickness"]) map["text-decoration-thickness"] = tok; }
        else if (!map["text-decoration-color"]) map["text-decoration-color"] = tok;
      }
    }
    if (map.border && (!map["border-width"] || !map["border-style"] || !map["border-color"])) {
      var bTokens = splitCssTokens(map.border);
      for (var b = 0; b < bTokens.length; b += 1) {
        var bt = bTokens[b];
        if (/^-?[\d.]+(?:px|dp|sp|em|rem)?$/i.test(bt)) { if (!map["border-width"]) map["border-width"] = bt; }
        else if (/^(none|hidden|dotted|dashed|solid|double|groove|ridge|inset|outset)$/i.test(bt)) { if (!map["border-style"]) map["border-style"] = bt.toLowerCase(); }
        else if (!map["border-color"]) { map["border-color"] = bt; }
      }
    }
    if (map["border-bottom"] && !/^(none|hidden|0(?:px|dp|sp|em|rem)?)$/i.test(map["border-bottom"].trim())) {
      var bbTokens = splitCssTokens(map["border-bottom"]), bbWidth = null, bbStyle = null, bbColor = null;
      for (var bi = 0; bi < bbTokens.length; bi += 1) {
        var bbt = bbTokens[bi];
        if (/^-?[\d.]+(?:px|dp|sp|em|rem)?$/i.test(bbt)) { if (!bbWidth) bbWidth = bbt; }
        else if (/^(none|hidden|dotted|dashed|solid|double|groove|ridge|inset|outset)$/i.test(bbt)) { if (!bbStyle) bbStyle = bbt.toLowerCase(); }
        else if (!bbColor) bbColor = bbt;
      }
      var bbZero = bbWidth && parseFloat(bbWidth) === 0;
      if (bbStyle !== "none" && bbStyle !== "hidden" && !bbZero && (bbStyle || bbWidth || bbColor)) {
        map.__borderBottomStyle = bbStyle || "solid";
        if (bbWidth) map.__borderBottomWidth = bbWidth;
        if (bbColor) map.__borderBottomColor = bbColor;
      }
    }
    if (/(?:linear|radial|conic)-gradient\(/i.test(map.background || "") || /(?:linear|radial|conic)-gradient\(/i.test(map["background-image"] || "")) {
      map.__hasGradient = "1";
    }
    if (/(?:^|[\s,])text(?:$|[\s,])/i.test(map["background-clip"] || "") || /(?:^|[\s,])text(?:$|[\s,])/i.test(map["-webkit-background-clip"] || "") || (String(map["-webkit-text-fill-color"] || "").trim().toLowerCase() === "transparent" && map.__hasGradient === "1")) {
      map.__isGradientText = "1";
    }
    return map;
  }
  function signedIntToCssColor(value) {
    if (value == null || value === "") return null;
    var num = Number(value);
    if (!Number.isFinite(num)) return null;
    var u = num >>> 0;
    var a = (u >>> 24) & 0xff;
    if (a <= 0) return null;
    var r = (u >>> 16) & 0xff;
    var g = (u >>> 8) & 0xff;
    var b = u & 0xff;
    if (a === 255) {
      return "#" + r.toString(16).padStart(2, "0").toUpperCase() + g.toString(16).padStart(2, "0").toUpperCase() + b.toString(16).padStart(2, "0").toUpperCase();
    }
    var alpha = Math.round((a / 255) * 1000) / 1000;
    return "rgba(" + r + "," + g + "," + b + "," + alpha + ")";
  }
  function resolveReedenGradientColor(raw, palette, preferVivid) {
    if (!raw || typeof raw !== "string") return null;
    var stopRegex = /var\((?:[^()]|\([^)]*\))*\)|color-mix\((?:[^()]|\([^)]*\))*\)|rgba?\([^)]+\)|\{[^}]+\}|#[0-9a-fA-F]{3,8}/gi;
    var matches = raw.match(stopRegex);
    if (!matches || !matches.length) return null;
    var resolved = [];
    for (var i = 0; i < matches.length; i += 1) {
      var argb = resolveReedenColor(matches[i], palette);
      if (argb) resolved.push(argb);
    }
    if (!resolved.length) return null;
    if (!preferVivid) return resolved[0];
    var best = resolved[0], bestScore = -1;
    for (var j = 0; j < resolved.length; j += 1) {
      var hex = resolved[j];
      var a = parseInt(hex.slice(1, 3), 16);
      var r = parseInt(hex.slice(3, 5), 16);
      var g = parseInt(hex.slice(5, 7), 16);
      var b = parseInt(hex.slice(7, 9), 16);
      var chroma = Math.max(r, g, b) - Math.min(r, g, b);
      var score = chroma * (a / 255);
      if (score > bestScore) { bestScore = score; best = hex; }
    }
    return bestScore > 0 ? best : resolved[0];
  }
  function resolveReedenColor(raw, palette) {
    if (!raw || typeof raw !== "string") return null;
    var value = unwrapCssVar(raw.trim());
    if (!value || /^(none|transparent|inherit|initial|unset|currentcolor)$/i.test(value)) return null;
    var mixInner = matchOuterParen(value, /^color-mix\(/i);
    if (mixInner != null) {
      var mixArgs = splitTopLevelCommas(mixInner);
      if (mixArgs.length >= 3) {
        function parseMixStop(stopText) {
          var toks = splitCssTokens(stopText), pct = null, exprToks = [];
          for (var ti = 0; ti < toks.length; ti += 1) {
            var pm = toks[ti].match(/^([\d.]+)%$/);
            if (pm && pct == null) pct = Math.max(0, Math.min(100, Number(pm[1])));
            else exprToks.push(toks[ti]);
          }
          return { expr: exprToks.join(" ").trim(), pct: pct };
        }
        var s1 = parseMixStop(mixArgs[1]), s2 = parseMixStop(mixArgs[2]);
        var s1T = /^transparent$/i.test(s1.expr), s2T = /^transparent$/i.test(s2.expr);
        if (s1T !== s2T) {
          var solidStop = s1T ? s2 : s1, transStop = s1T ? s1 : s2;
          var mixWeight = solidStop.pct != null ? solidStop.pct : (transStop.pct != null ? 100 - transStop.pct : 50);
          var baseMix = resolveReedenColor(solidStop.expr, palette);
          if (!baseMix) return null;
          var baseA = parseInt(baseMix.slice(1, 3), 16);
          var scaledA = Math.round(Math.max(0, Math.min(255, baseA * (mixWeight / 100))));
          if (scaledA <= 0) return null;
          return "#" + scaledA.toString(16).padStart(2, "0").toUpperCase() + baseMix.slice(3);
        }
        return resolveReedenColor(s1.expr, palette) || resolveReedenColor(s2.expr, palette);
      }
      return null;
    }
    if (/gradient\(/i.test(value)) {
      return resolveReedenGradientColor(value, palette, false);
    }
    var tokenMatch = value.match(/^\{([A-Za-z][A-Za-z0-9_-]*)(?:\s*\|\s*(?:a|alpha)\s*:\s*([\d.]+%?))?\}$/i);
    if (tokenMatch) {
      var tokenName = tokenMatch[1], alphaRaw = tokenMatch[2], baseColor = null;
      if (palette) {
        if (palette[tokenName]) baseColor = palette[tokenName];
        else {
          var lowerToken = tokenName.toLowerCase();
          var keys = Object.keys(palette);
          for (var ki = 0; ki < keys.length; ki += 1) {
            if (keys[ki].toLowerCase() === lowerToken) { baseColor = palette[keys[ki]]; break; }
          }
        }
      }
      if (!baseColor) return null;
      var baseArgb = toArgb(baseColor, 255, "#FF000000");
      if (!alphaRaw) return baseArgb;
      var alphaFloat = alphaRaw.slice(-1) === "%" ? parseFloat(alphaRaw) / 100 : parseFloat(alphaRaw);
      if (!Number.isFinite(alphaFloat)) return baseArgb;
      var alphaInt = alphaFloat <= 1 ? Math.round(Math.max(0, Math.min(1, alphaFloat)) * 255) : Math.round(Math.max(0, Math.min(255, alphaFloat)));
      return "#" + alphaInt.toString(16).padStart(2, "0").toUpperCase() + baseArgb.slice(3);
    }
    var named = ({ white: "#FFFFFFFF", black: "#FF000000", red: "#FFFF0000", green: "#FF008000", blue: "#FF0000FF", yellow: "#FFFFFF00", gray: "#FF808080", grey: "#FF808080" })[value.toLowerCase()];
    if (named) return named;
    var hexMatch = value.match(/^#([0-9a-fA-F]{3,8})$/);
    if (hexMatch) {
      var hex = hexMatch[1].toUpperCase();
      if (hex.length === 3) return "#FF" + hex[0] + hex[0] + hex[1] + hex[1] + hex[2] + hex[2];
      if (hex.length === 4) return "#" + hex[3] + hex[3] + hex[0] + hex[0] + hex[1] + hex[1] + hex[2] + hex[2];
      if (hex.length === 6) return "#FF" + hex;
      // Reeden CSS stores 8-digit colors as Android #AARRGGBB, matching schema
      // and template tokens; rotating them as CSS #RRGGBBAA corrupts MD3 colors.
      if (hex.length === 8) return "#" + hex;
    }
    var rgbMatch = value.match(/^rgba?\(\s*([\d.]+)\s*[,\s]\s*([\d.]+)\s*[,\s]\s*([\d.]+)(?:\s*[,/]\s*([\d.]+%?))?\s*\)$/i);
    if (rgbMatch) {
      var r = Math.max(0, Math.min(255, Math.round(Number(rgbMatch[1]))));
      var g = Math.max(0, Math.min(255, Math.round(Number(rgbMatch[2]))));
      var b = Math.max(0, Math.min(255, Math.round(Number(rgbMatch[3]))));
      var a = 255;
      if (rgbMatch[4] != null) {
        var aRaw = rgbMatch[4];
        var aNum = aRaw.slice(-1) === "%" ? parseFloat(aRaw) / 100 : parseFloat(aRaw);
        if (Number.isFinite(aNum)) a = aNum <= 1 ? Math.round(Math.max(0, Math.min(1, aNum)) * 255) : Math.round(Math.max(0, Math.min(255, aNum)));
      }
      if (a <= 0) return null;
      return "#" + a.toString(16).padStart(2, "0").toUpperCase() + r.toString(16).padStart(2, "0").toUpperCase() + g.toString(16).padStart(2, "0").toUpperCase() + b.toString(16).padStart(2, "0").toUpperCase();
    }
    return null;
  }
  function parseCssLengthPx(raw, baseSize) {
    if (raw == null) return null;
    var match = String(raw).trim().match(/^(-?[\d.]+)\s*(px|sp|dp|em|rem|%)?$/i);
    if (!match) return null;
    var val = Number(match[1]);
    if (!Number.isFinite(val)) return null;
    var unit = (match[2] || "px").toLowerCase();
    if (unit === "em" || unit === "rem") return val * number(baseSize, 17);
    if (unit === "%") return (val / 100) * number(baseSize, 17);
    return val;
  }
  function parseReedenNineSlice(nineSliceStr, imgW, imgH, isVarFallback) {
    if (!nineSliceStr) return null;
    function clamp01(v) { return Math.max(0, Math.min(1, v)); }
    // Rounding normalized edges to six decimals can flip a half-pixel
    // decision on a differently sized bitmap. Resolve each axis in actual
    // image pixels once. On downsampling keep the pixel under the centre
    // of a subpixel stretch region, including seams against the far edge.
    function sourcePair(a,b,size) {
      size=Math.max(1,Math.round(size));
      var start=Math.round(a*size+1e-8), end=Math.round(b*size+1e-8);
      if (start+end>=size) {
        start=Math.max(0,Math.min(size-1,Math.floor((1+a-b)*size/2+1e-8)));
        end=size-start-1;
      }
      return [start/size,end/size];
    }
    var full = String(nineSliceStr).match(/^\s*([\d.]+)\s+([\d.]+)\s+([\d.]+)\s+([\d.]+)\s*\/\s*([\d.]+)\s+([\d.]+)(?:\s*\/\s*[\d.]+\s+[\d.]+\s+[\d.]+\s+[\d.]+)?\s*$/);
    var top, right, bottom, left, refW, refH;
    if (full) {
      var x1 = Number(full[1]), y1 = Number(full[2]), x2 = Number(full[3]), y2 = Number(full[4]);
      var declW = Number(full[5]), declH = Number(full[6]);
      if (![x1, y1, x2, y2, declW, declH].every(Number.isFinite) || declW <= 0 || declH <= 0) return null;
      refW = imgW > 0 ? imgW : declW;
      refH = imgH > 0 ? imgH : declH;
      if (x2 >= x1 && y2 >= y1 && x2 <= declW && y2 <= declH) {
        left = clamp01(x1 / declW);
        top = clamp01(y1 / declH);
        right = clamp01((declW - x2) / declW);
        bottom = clamp01((declH - y2) / declH);
      } else if (x1 >= 0 && y1 >= 0 && x2 >= 0 && y2 >= 0 && x1 + x2 < declW && y1 + y2 < declH) {
        left = clamp01(x1 / declW);
        top = clamp01(y1 / declH);
        right = clamp01(x2 / declW);
        bottom = clamp01(y2 / declH);
      } else {
        return null;
      }
    } else {
      var shortMatch = String(nineSliceStr).match(/^\s*([\d.]+)\s+([\d.]+)\s+([\d.]+)\s+([\d.]+)\s*$/);
      if (!shortMatch || !(imgW > 0 && imgH > 0)) return null;
      refW = imgW; refH = imgH;
      var n1 = Number(shortMatch[1]), n2 = Number(shortMatch[2]), n3 = Number(shortMatch[3]), n4 = Number(shortMatch[4]);
      if (![n1, n2, n3, n4].every(Number.isFinite)) return null;
      if (isVarFallback && n3 > n1 && n4 > n2 && n3 <= imgW && n4 <= imgH) {
        left = clamp01(n1 / imgW);
        top = clamp01(n2 / imgH);
        right = clamp01((imgW - n3) / imgW);
        bottom = clamp01((imgH - n4) / imgH);
      } else {
        top = clamp01(n1 / imgH);
        right = clamp01(n2 / imgW);
        bottom = clamp01(n3 / imgH);
        left = clamp01(n4 / imgW);
      }
    }
    var hs=sourcePair(left,right,refW), vs=sourcePair(top,bottom,refH);
    return { npTop:vs[0], npRight:hs[1], npBottom:vs[1], npLeft:hs[0] };
  }
  function md3NineSliceToReeden(rule, imgW, imgH) {
    if (!rule || Number(rule.bgImageFit) !== 3 || !(imgW > 0 && imgH > 0)) return null;
    function clamp01(v, fallback) {
      var n = Number(v);
      return Number.isFinite(n) ? Math.max(0, Math.min(1, n)) : fallback;
    }
    var npLeft = clamp01(rule.npLeft, 0.1);
    var npTop = clamp01(rule.npTop, 0.1);
    var npRight = clamp01(rule.npRight, 0.1);
    var npBottom = clamp01(rule.npBottom, 0.1);
    var x1 = Math.max(0, Math.min(imgW - 1, Math.round(npLeft * imgW)));
    var x2 = Math.max(x1 + 1, Math.min(imgW, imgW - Math.round(npRight * imgW)));
    var y1 = Math.max(0, Math.min(imgH - 1, Math.round(npTop * imgH)));
    var y2 = Math.max(y1 + 1, Math.min(imgH, imgH - Math.round(npBottom * imgH)));
    return x1 + " " + y1 + " " + x2 + " " + y2 + " / " + imgW + " " + imgH;
  }
  function base64ToBytes(value) {
    var binary = atob(String(value || ""));
    return Uint8Array.from(binary, function (char) { return char.charCodeAt(0); });
  }
  function bytesToBase64(value) {
    var bytes = bytesOf(value);
    var binary = "";
    for (var index = 0; index < bytes.length; index += 0x8000) binary += String.fromCharCode.apply(null, bytes.subarray(index, index + 0x8000));
    return btoa(binary);
  }
  function cryptoApi() {
    if (typeof crypto === "undefined" || !crypto.subtle) throw new Error("当前浏览器不支持 Readingo 主题包所需的加密功能。");
    return crypto;
  }
  async function readingoKey(salt, passwordProtected, password) {
    var secret = passwordProtected ? String(password || "") : READINGO_BUILTIN_KEY;
    if (passwordProtected && !secret) throw new Error("这个 Readingo 主题包有密码保护，请提供文件密码。");
    var sourceKey = await cryptoApi().subtle.importKey("raw", encoder.encode(secret), "HKDF", false, ["deriveKey"]);
    return cryptoApi().subtle.deriveKey({ name: "HKDF", hash: "SHA-256", salt: salt, info: encoder.encode(READINGO_HKDF_INFO) }, sourceKey, { name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]);
  }
  function readingoHeader(bytes) {
    if (!isReadingo2Bytes(bytes)) throw new Error("这不是有效的 Readingo .rgshare2 主题包。");
    var version = bytes[8];
    var metaLength = new DataView(bytes.buffer, bytes.byteOffset + 9, 4).getUint32(0, false);
    var metaStart = 13; var payloadStart = metaStart + metaLength;
    if (version !== 1 || payloadStart >= bytes.length) throw new Error("不支持的 Readingo rgshare2 版本。");
    var metadata = JSON.parse(decoder.decode(bytes.subarray(metaStart, payloadStart)));
    var encryption = metadata.encryption || {};
    if (encryption.algorithm !== "AES.GCM") throw new Error("不支持的 Readingo 加密算法。");
    return {metadata:metadata, payloadStart:payloadStart};
  }
  async function decryptReadingo2(bytes, password) {
    var header = readingoHeader(bytes);
    var metadata = header.metadata, payloadStart = header.payloadStart, encryption = metadata.encryption;
    var key = await readingoKey(base64ToBytes(encryption.salt), Boolean(encryption.passwordProtected), password);
    try {
      var plain = await cryptoApi().subtle.decrypt({ name: "AES-GCM", iv: base64ToBytes(encryption.nonce), tagLength: 128 }, key, bytes.subarray(payloadStart));
      return { bytes: new Uint8Array(plain), metadata: metadata };
    } catch (error) { throw new Error(encryption.passwordProtected ? "Readingo 主题包密码不正确。" : "Readingo 主题包解密失败。"); }
  }
  async function encryptReadingo2(payload) {
    var salt = new Uint8Array(32); var nonce = new Uint8Array(12);
    cryptoApi().getRandomValues(salt); cryptoApi().getRandomValues(nonce);
    var metadata = { encryption: { algorithm: "AES.GCM", keyDerivation: "builtin-v1", nonce: bytesToBase64(nonce), passwordProtected: false, salt: bytesToBase64(salt) }, format: "rgshare2", payload: { originalExtension: "rgshare" }, shareType: "theme", version: 1 };
    var metadataBytes = encoder.encode(compactJson(metadata));
    var key = await readingoKey(salt, false, null);
    var encrypted = new Uint8Array(await cryptoApi().subtle.encrypt({ name: "AES-GCM", iv: nonce, tagLength: 128 }, key, bytesOf(payload)));
    var result = new Uint8Array(13 + metadataBytes.length + encrypted.length);
    result.set(READINGO_HEADER, 0); result[8] = 1;
    new DataView(result.buffer).setUint32(9, metadataBytes.length, false);
    result.set(metadataBytes, 13); result.set(encrypted, 13 + metadataBytes.length);
    return result;
  }
  async function loadReadingo(input, password) {
    var sourceBytes = await inputBytes(input);
    var decoded = isReadingo2Bytes(sourceBytes) ? await decryptReadingo2(sourceBytes, password) : { bytes: sourceBytes, metadata: null };
    if (!isZipBytes(decoded.bytes)) throw new Error("这不是有效的 Readingo .rgshare/.rgshare2 主题包。");
    var zip = await JSZip.loadAsync(decoded.bytes);
    // Legacy reader themes carry a second theme.json. Do not treat a
    // component manifest as the package manifest based on insertion order.
    function packageFile(name) {
      var matches = Object.keys(zip.files).filter(function (key) {
        return !zip.files[key].dir && basename(key).toLowerCase() === name && !/(^|\/)__MACOSX\//.test(key);
      });
      return matches.sort(function (a, b) { return a.split("/").length - b.split("/").length; })[0] || null;
    }
    var themePath = packageFile("theme.json");
    var androidPath = packageFile("android.json");
    var metaPath = packageFile("meta.json");
    if (!themePath) throw new Error("Readingo 主题包中缺少 theme.json。");
    return { bytes: sourceBytes, payload: decoded.bytes, metadata: decoded.metadata, zip: zip, themePath: themePath, androidPath: androidPath, metaPath: metaPath, theme: await readJson(zip, themePath), android: androidPath ? await readJson(zip, androidPath) : {}, meta: metaPath ? await readJson(zip, metaPath) : {} };
  }

  async function loadArchiveZip(input) {
    var bytes = await inputBytes(input);
    if (bytes[0] !== 0x50 || bytes[1] !== 0x4b) throw new Error("这不是有效的 ZIP 文件。");
    return { bytes: bytes, zip: await JSZip.loadAsync(bytes) };
  }
  async function classifyArchiveInput(input) {
    var loaded = await loadArchiveZip(input);
    if (findByBasename(loaded.zip, "appearance_kit.json")) loaded.type = "appearance";
    else if (findByBasename(loaded.zip, "manifest.json")) loaded.type = "md3";
    else if (findByBasename(loaded.zip, "readConfig.json")) loaded.type = "layout";
    else loaded.type = "unknown";
    return loaded;
  }
  async function parseAppearance(input) {
    var loaded = input && input.type === "appearance" ? input : await classifyArchiveInput(input);
    if (loaded.type !== "appearance") throw new Error("ZIP 中没有 appearance_kit.json。");
    var appearancePath = findByBasename(loaded.zip, "appearance_kit.json");
    var appearance = await readJson(loaded.zip, appearancePath);
    var components = [];
    for (var descriptor of appearance.components || []) {
      var componentPath = loaded.zip.file(descriptor.path) ? descriptor.path : findByBasename(loaded.zip, basename(descriptor.path));
      if (!componentPath) continue;
      var nestedZip = await JSZip.loadAsync(await loaded.zip.file(componentPath).async("uint8array"));
      components.push(await readAppearanceComponent(descriptor, nestedZip));
    }
    return { zip: loaded.zip, appearance: appearance, components: components };
  }

  async function readAppearanceComponent(descriptor, nestedZip) {
    var configName = ({ THEME: "theme.json", TOP_BAR: "top_bar.json", NAVIGATION_BAR: "navigation.json", COVER_COLLECTION: "collection.json" })[descriptor.type];
    var configPath = configName ? findByBasename(nestedZip, configName) : null;
    return { descriptor: descriptor, zip: nestedZip, configPath: configPath, config: configPath ? await readJson(nestedZip, configPath) : null, baseDir: dirname(configPath || "") };
  }
  // Reader packages can contain placeholders instead of the original image. Avoid
  // switching to image mode on an empty background (white text would disappear).
  function usableReaderImage(bytes) {
    if (!bytes || bytes.length < 24) return false;
    var type = detectImageExtension(bytes);
    if (type === "png") return bytes.length >= 45 && decoder.decode(bytes.subarray(12, 16)) === "IHDR";
    if (type === "jpg" || type === "gif" || type === "webp") return true;
    // Preserve other binary formats (BMP, HEIF, AVIF, etc.) and vector images.
    var head = decoder.decode(bytes.subarray(0, 128));
    return /<svg[\s>]|<\?xml/i.test(head) || /[\x00-\x08\x0e-\x1f\ufffd]/.test(head);
  }

  function fallbackPaper(text, night, warnings) {
    var ink = readerArgb(text, night ? "#FFEEEEEE" : "#FF303030");
    var note = (night ? "夜间" : "日间") + "阅读背景图缺失或损坏，已根据正文字色改用纯色背景。";
    if (warnings && !warnings.includes(note)) warnings.push(note);
    return brightness(ink) >= 125 ? "#191919" : "#FFFFFF";
  }

  async function parseLayout(input, warnings) {
    if (!input) return null;
    var loaded = input && input.type === "layout" ? input : await classifyArchiveInput(input);
    if (loaded.type !== "layout") throw new Error("ZIP 中没有 readConfig.json。");
    var configPath = findByBasename(loaded.zip, "readConfig.json");
    var config = await readJson(loaded.zip, configPath);
    var backgrounds = new Map();
    if (warnings) {
      for (var suffix of ["", "Night"]) {
        if (Number(config["bgType" + suffix]) !== 2) continue;
        var path = resolveLayoutAsset(loaded.zip, config["bgStr" + suffix], configPath);
        if (path && !backgrounds.has(path)) backgrounds.set(path, await fileBytes(loaded.zip, path));
        if (path && usableReaderImage(backgrounds.get(path))) continue;
        config["bgType" + suffix] = 0;
        config["bgStr" + suffix] = fallbackPaper(config["textColor" + suffix], !!suffix, warnings);
      }
    }
    return { zip: loaded.zip, configPath: configPath, config: config, backgrounds: backgrounds };
  }
  async function parseMd3Theme(input) {
    var loaded = input && input.type === "md3" ? input : await classifyArchiveInput(input);
    if (loaded.type !== "md3") throw new Error("ZIP 中没有 manifest.json。请上传阅读 MD3 应用主题包。");
    var manifestPath = findByBasename(loaded.zip, "manifest.json");
    return { zip: loaded.zip, manifest: await readJson(loaded.zip, manifestPath) };
  }
  function componentOf(parsed, type, isNight) {
    return parsed.components.find(function (item) { return item.descriptor.type === type && Boolean(item.descriptor.isNight) === Boolean(isNight); }) || null;
  }
  function modeKey(isNight) { return isNight ? "dark" : "light"; }
  function modeLabel(isNight) { return isNight ? "\u591c\u95f4" : "\u65e5\u95f4"; }
  function hasMode(theme, isNight) { return Boolean(theme && theme[modeKey(isNight)]); }
  function resolveComponentPath(component, relativePath) {
    if (!component || !relativePath) return null;
    var direct = joinPath(component.baseDir, relativePath);
    return component.zip.file(direct) ? direct : findByBasename(component.zip, basename(relativePath));
  }
  function componentImagePaths(component, config) {
    var paths = [];
    var declared = config && Array.isArray(config.images) ? config.images : (config && config.config && Array.isArray(config.config.images) ? config.config.images : []);
    for (var declaredEntry of declared) {
      var declaredPath = typeof declaredEntry === "string" ? declaredEntry : declaredEntry && (declaredEntry.path || declaredEntry.file || declaredEntry.src || declaredEntry.url);
      var resolved = resolveComponentPath(component, declaredPath);
      if (resolved && paths.indexOf(resolved) < 0) paths.push(resolved);
    }
    if (!component || !component.zip) return paths;
    // Keep valid declared ordering, then append any image files that were not
    // resolvable from collection.json (broken relative paths are common in
    // exports made by older app versions).
    var base = normalizePath(component.baseDir || "");
    var extras = [];
    for (var path of Object.keys(component.zip.files)) {
      if (component.zip.files[path].dir || (base && dirname(path) !== base && dirname(path).indexOf(base + "/") !== 0)) continue;
      if (/\.(png|jpe?g|gif|webp|bmp)$/i.test(path) && basename(path).toLowerCase() !== "meta.json" && paths.indexOf(path) < 0) extras.push(path);
    }
    extras.sort(function (left, right) { return left.localeCompare(right, "zh-CN", { numeric: true }); });
    return paths.concat(extras);
  }

  function reedenBase(parsed, section, id, configName) {
    if (id && parsed.zip.file(section + "/" + id + "/" + configName)) return section + "/" + id;
    // Older packs sometimes omit IDs. A sole entry can be shared by both
    // modes, but a dangling ID must never borrow an arbitrary other entry.
    var matches = Object.keys(parsed.zip.files).filter(function (path) {
      var parts = path.split("/");
      return parts.length === 3 && parts[0] === section && parts[2] === configName &&
        (!id || parts[1].toLowerCase() === String(id).toLowerCase());
    });
    return matches.length === 1 ? dirname(matches[0]) : null;
  }

  async function buildArchiveTheme(parsed, source, isNight, warnings) {
    var name = safeName(parsed.theme.name || source.name || "Reeden 主题");
    var nested = new JSZip();
    var folder = nested.folder(name);
    var config = {
      accentColor: stripAlpha(source.accentColor || source.primaryColor, isNight ? "#F5F5F5" : "#315F4C"),
      backgroundColor: stripAlpha(source.backgroundColor, isNight ? "#000000" : "#F2F3F5"),
      backgroundImgBlur: 0,
      bottomBackground: stripAlpha(source.inputBackgroundColor || source.cardColor, isNight ? "#171719" : "#FFFFFF"),
      cardColor: stripAlpha(source.cardColor, isNight ? "#171719" : "#FFFFFF"),
      dialogAlpha: 100,
      fontScale: 0,
      isNightTheme: Boolean(isNight),
      mutedColor: stripAlpha(source.mutedColor, isNight ? "#303030" : "#E9EAED"),
      panelBackgroundScaleType: "crop",
      panelBorderAlpha: alphaPercent(source.borderColor, 100),
      panelBorderColor: stripAlpha(source.borderColor, isNight ? "#242426" : "#D7DAE0"),
      primaryColor: stripAlpha(source.primaryColor || source.accentColor, isNight ? "#F5F5F5" : "#315F4C"),
      searchFieldBackgroundColor: stripAlpha(source.searchFieldBackgroundColor, isNight ? "#1C1C1D" : "#FFFFFF"),
      tabBackgroundColor: stripAlpha(source.tabBackgroundColor, isNight ? "#1C1C20" : "#E1E3E8"),
      themeName: name,
      titleFontColor: stripAlpha(source.foregroundColor, isNight ? "#FFFFFF" : "#171717"),
      transparentNavBar: true,
      uiCornerReplyFollow: true,
      uiCornerScale: 1,
      uiCornerSearchFollow: true,
      uiFontColor: stripAlpha(source.foregroundColor, isNight ? "#FFFFFF" : "#171717"),
      uiLayoutAlpha: source.cardBackgroundImageOpacity != null ? Math.round(number(source.cardBackgroundImageOpacity, 1) * 100) : alphaPercent(source.cardColor, 100)
    };
    {
      var mode = modeKey(isNight);
      var background = await fileBytes(parsed.zip, mode + "/theme_bg.img");
      if (background) {
        var backgroundName = "background." + detectImageExtension(background, "theme_bg.img");
        folder.file(backgroundName, background);
        config.backgroundImgPath = backgroundName;
      }
      var panel = await fileBytes(parsed.zip, mode + "/card_bg.img");
      if (panel) {
        var panelName = "panel_background." + detectImageExtension(panel, "card_bg.img");
        folder.file(panelName, panel);
        config.panelBackgroundImgPath = panelName;
      }
      if (!background) warnings.push(modeLabel(isNight) + "应用主题未携带主背景图，已使用纯色。");
    }
    folder.file("theme.json", jsonText({ config: config, dirName: name, isNightTheme: Boolean(isNight), name: name, updatedAt: Date.now() }));
    return { name: name, zip: nested };
  }

  function reedenNavbarBase(parsed, id) {
    var folders = new Set();
    Object.keys(parsed.zip.files).forEach(function (path) {
      var match = /^(navbar_pack\/([^/]+))\//i.exec(path);
      if (match && !parsed.zip.files[path].dir && (!id || match[2].toLowerCase() === String(id).toLowerCase())) folders.add(match[1]);
    });
    return folders.size === 1 ? Array.from(folders)[0] : null;
  }

  async function findReedenNavbarIcon(zip, base, reedenName, state, slotIndex, meta) {
    var REEDEN_NAV_ORDER = ["home", "bookshelf", "feature", "statistics", "notes", "settings"];
    var exact = joinPath(base, reedenName + "_" + state + ".png");
    if (zip.file(exact)) return { path: exact, bytes: await zip.file(exact).async("uint8array") };

    var prefixLower = normalizePath(base).replace(/\/+$/, "").toLowerCase() + "/";
    var entries = Object.keys(zip.files).filter(function (rawKey) {
      if (zip.files[rawKey].dir) return false;
      var norm = normalizePath(rawKey).toLowerCase();
      return norm.indexOf(prefixLower) === 0 && basename(norm) !== "meta.json";
    }).map(function (rawKey) {
      var norm = normalizePath(rawKey);
      var rel = norm.slice(prefixLower.length);
      return { rawKey: rawKey, norm: norm, lowerRel: rel.toLowerCase(), base: basename(rel).toLowerCase() };
    });
    if (!entries.length) return null;

    var stateAliases = state === "selected"
      ? ["selected", "active", "checked", "focus", "focused", "pressed", "on"]
      : ["normal", "unselected", "default", "inactive", "off"];
    var extPattern = "(?:png|webp|jpe?g|gif|svg|img)";
    var matched = null;

    for (var alias of stateAliases) {
      var nameAfterRe = new RegExp("^" + reedenName + "[_-]?" + alias + "\\." + extPattern + "$");
      var nameBeforeRe = new RegExp("^" + alias + "[_-]" + reedenName + "\\." + extPattern + "$");
      var dirRe = new RegExp("^" + alias + "/" + reedenName + "\\." + extPattern + "$");
      matched = entries.find(function (entry) {
        return nameAfterRe.test(entry.base) || nameBeforeRe.test(entry.base) || dirRe.test(entry.lowerRel);
      });
      if (matched) break;
    }

    if (!matched && slotIndex >= 0) {
      var hasNamedSlot = entries.some(function (entry) {
        return REEDEN_NAV_ORDER.some(function (nav) {
          return new RegExp("(?:^|[^a-z])" + nav + "(?:[^a-z]|$)").test(entry.lowerRel);
        });
      });
      var allowPositional = (meta && meta.matchMode && String(meta.matchMode).toLowerCase() !== "bytype") || !hasNamedSlot;
      if (allowPositional) {
        var zeroRe = new RegExp("^(?:tab|icon|slot|item|pos|nav)?[_-]?0[_-]?(?:normal|selected|unselected|active|default|checked|focus|focused|pressed|on|inactive|off)\\." + extPattern + "$");
        var zeroDirRe = new RegExp("^(?:normal|selected|unselected|active|default)/(?:tab|icon|slot|item|pos|nav)?[_-]?0\\." + extPattern + "$");
        var hasZero = entries.some(function (entry) { return zeroRe.test(entry.base) || zeroDirRe.test(entry.lowerRel); });
        var idx = hasZero ? slotIndex : slotIndex + 1;
        for (var posAlias of stateAliases) {
          var posAfterRe = new RegExp("^(?:tab|icon|slot|item|pos|nav)?[_-]?" + idx + "[_-]?" + posAlias + "\\." + extPattern + "$");
          var posBeforeRe = new RegExp("^" + posAlias + "[_-](?:tab|icon|slot|item|pos|nav)?[_-]?" + idx + "\\." + extPattern + "$");
          var posDirRe = new RegExp("^" + posAlias + "/(?:tab|icon|slot|item|pos|nav)?[_-]?" + idx + "\\." + extPattern + "$");
          matched = entries.find(function (entry) {
            return posAfterRe.test(entry.base) || posBeforeRe.test(entry.base) || posDirRe.test(entry.lowerRel);
          });
          if (matched) break;
        }
      }
    }

    if (!matched) return null;
    var bytes = await zip.file(matched.rawKey).async("uint8array");
    return bytes ? { path: matched.norm, bytes: bytes } : null;
  }

  function navigationStyle(value) {
    var nav = value || {};
    return {
      opacity: Math.min(100, nonNegativeLayoutValue(nav.opacity, 72)),
      borderAlpha: Math.min(100, nonNegativeLayoutValue(nav.borderAlpha, 100)),
      borderColor: Number.isInteger(nav.borderColor) ? nav.borderColor : null,
      effectMode: nav.effectMode === "solid" ? "solid" : "glass",
      layoutMode: ["sidebar", "standard", "floating"].indexOf(nav.layoutMode) >= 0 ? nav.layoutMode : "floating",
      hideSearchInFloatingStyle: nav.hideSearchInFloatingStyle !== false,
      sidebarGravity: nav.sidebarGravity === "end" ? "end" : "start"
    };
  }

  async function buildArchiveNavbar(parsed, isNight) {
    var source = parsed.theme[modeKey(isNight)] || {};
    var id = source.navbarPackId;
    var base = reedenNavbarBase(parsed, id);
    if (!base) return null;
    var metaPath = findFilePath(parsed.zip, function (path) { return path.toLowerCase() === joinPath(base, "meta.json").toLowerCase(); });
    var meta = metaPath ? await readJson(parsed.zip, metaPath) : {};
    var name = safeName(meta.name || parsed.theme.name || "Reeden Navigation");
    var nested = new JSZip();
    var folder = nested.folder(name);
    var icons = {};
    var iconOrder = ["home", "bookshelf", "feature", "statistics", "notes", "settings"];
    for (var reedenName of Object.keys(reedenToArchiveNav)) {
      var archiveName = reedenToArchiveNav[reedenName];
      var slotIndex = iconOrder.indexOf(reedenName);
      if (archiveName === "search_single") {
        var foundSearch = await findReedenNavbarIcon(parsed.zip, base, reedenName, "normal", slotIndex, meta)
          || await findReedenNavbarIcon(parsed.zip, base, reedenName, "selected", slotIndex, meta);
        if (foundSearch) {
          var searchExt = detectImageExtension(foundSearch.bytes, foundSearch.path);
          if (searchExt === "img") searchExt = "png";
          var searchTarget = "search_single." + searchExt;
          folder.file(searchTarget, foundSearch.bytes);
          icons.search_single = searchTarget;
        }
        continue;
      }
      for (var state of ["normal", "selected"]) {
        var foundIcon = await findReedenNavbarIcon(parsed.zip, base, reedenName, state, slotIndex, meta);
        if (!foundIcon) continue;
        var ext = detectImageExtension(foundIcon.bytes, foundIcon.path);
        if (ext === "img") ext = "png";
        var target = archiveName + "_" + state + "." + ext;
        folder.file(target, foundIcon.bytes);
        icons[archiveName + "_" + state] = target;
      }
    }
    if (!Object.keys(icons).length) return null;
    var style = navigationStyle(meta.archiveNavigation);
    folder.file("navigation.json", jsonText(Object.assign({}, style, {
      icons: icons, isNightMode: Boolean(isNight), name: name, updatedAt: Date.now()
    })));
    return { name: name, style: style, zip: nested };
  }

  async function buildArchiveCover(parsed, isNight) {
    var source = parsed.theme[modeKey(isNight)] || {};
    var id = source.coverGalleryId;
    var base = reedenBase(parsed, "cover_gallery", id, "meta.json");
    if (!base) return null;
    var meta = parsed.zip.file(joinPath(base, "meta.json")) ? await readJson(parsed.zip, joinPath(base, "meta.json")) : {};
    var name = safeName(meta.name || parsed.theme.name || "Reeden 封面集");
    var collectionId = makeId();
    var nested = new JSZip();
    var folder = nested.folder("export_" + name + "_" + Date.now());
    var paths = Object.keys(parsed.zip.files).filter(function (path) {
      return !parsed.zip.files[path].dir && dirname(path) === base && basename(path).toLowerCase() !== "meta.json";
    }).sort(function (left, right) { return left.localeCompare(right, "zh-CN", { numeric: true }); });
    var images = [];
    for (var index = 0; index < paths.length; index += 1) {
      var bytes = await fileBytes(parsed.zip, paths[index]);
      var target = "images/cover_" + (index + 1) + "." + detectImageExtension(bytes, paths[index]);
      folder.file(target, bytes);
      images.push(target);
    }
    if (!images.length) return null;
    folder.file("collection.json", jsonText({ dirName: name, id: collectionId, images: images, isNight: Boolean(isNight), mode: "random", name: name, updatedAt: Date.now() }));
    return { name: name, id: collectionId, zip: nested };
  }

  async function loadReedenReaderMode(parsed, isNight, warnings) {
    var source = parsed.theme[modeKey(isNight)];
    if (!source) return null;
    var readerId = source.readerColorSchemaId;
    var base = reedenBase(parsed, "reader_schema", readerId, "schema.json");
    if (!base && readerId && warnings) warnings.push(modeLabel(isNight) + "阅读排版引用失效，已跳过该项。");
    var schema = base ? await readJson(parsed.zip, joinPath(base, "schema.json")) : null;
    var image = base ? await fileBytes(parsed.zip, joinPath(base, "bg.img")) : null;
    if (warnings && schema && (image || schema.backgroundImageUrl) && !usableReaderImage(image)) {
      image = null;
      schema.backgroundImageUrl = null;
      schema.backgroundColor = fallbackPaper(schema.textColor, isNight, warnings);
    }
    // Preserve transparent slots, image backgrounds and inspection data.
    if (warnings && schema && !image && schema.backgroundColor && schema.textColor) {
      var opaque = function (v) { return /^#(?:ff)?[0-9a-f]{6}$/i.test(String(v)); };
      var paper = brightness(schema.backgroundColor);
      ["headerStatusBarFontColor","footerStatusBarFontColor"].forEach(function (key) {
        if (!opaque(schema.backgroundColor) || !opaque(schema.textColor) || !opaque(schema[key]) ||
            Math.abs(brightness(schema[key])-paper) >= 20 || Math.abs(brightness(schema.textColor)-paper) < 80) return;
        schema[key] = schema.textColor;
        warnings.push((isNight ? "夜间" : "日间") + (key === "headerStatusBarFontColor" ? "页眉" : "页脚") +
          "与纯色背景过于接近，已采用正文颜色。");
      });
    }
    var layout = schema ? parseNested(schema.layoutConfig) : {};
    if (schema && (!layout || !Object.keys(layout).length)) {
      var other = parsed.theme[modeKey(!isNight)];
      var otherBase = other && other.readerColorSchemaId && reedenBase(parsed, "reader_schema", other.readerColorSchemaId, "schema.json");
      var sibling = otherBase && otherBase !== base && await readJson(parsed.zip, joinPath(otherBase, "schema.json"));
      var shared = sibling && parseNested(sibling.layoutConfig);
      // A colour-only export leaves typography to Reeden's local reader.
      // Only supply measured defaults when neither mode carries a layout.
      if (shared && Object.keys(shared).length) layout = shared;
      else {
        layout = {fontSize:22, txtTitleFontSizeDiff:6, titleAlign:"center", titlePaddingBottom:12,
          paddingLeft:20,paddingRight:20,contentPaddingTop:16,contentPaddingBottom:16,
          lineSpacing:17,paragraphSpacing:17,headerPaddingLeft:0,footerPaddingLeft:0,footerPaddingRight:0,
          headerPaddingTop:8,footerPaddingBottom:8,statusItemTypeHeaderLeft:"chapterName",
          statusItemTypeFooterLeft:"time",statusItemTypeFooterRight:"pageInChapter"};
        var note = "源主题未包含阅读排版，已按测试机阅读页估算字号、边距和页眉页脚，可能与本机设置不同。";
        if (warnings && !warnings.includes(note)) warnings.push(note);
      }
    }
    var entry = schema && parsed.zip.file(joinPath(base, "schema.json"));
    // Generated packages can distinguish a system inset from manual
    // padding. Baseline spacing itself never depends on these hints.
    var hints = String(entry && entry.comment || "").split("|");
    if (hints[0] === nativePitchNote(layout) + "/system-top/" + layout.headerPaddingTop) {
      Object.defineProperty(layout, "md3SystemTop", {value:true});
    }
    if (layout.md3SystemTop || hints[0] === nativePitchNote(layout)) {
      Object.defineProperty(layout, "hasInsetHint", {value:true});
    }
    var title = /^title-v1\/(-?\d+)\/(\d{1,3})\/(-?\d{1,3})$/.exec(hints[1] || "");
    if (title && +title[1] === layout.txtTitleFontSizeDiff && +title[2] > 0 && +title[2] <= 120 && Math.abs(+title[3]) <= 120) {
      Object.defineProperty(layout, "md3TitleLines", { value: { extra:+title[2], sub:+title[3] } });
    }
    var bars = /^bars-v1\/([01])([01])([01])([01])([01])$/.exec(hints[2] || "");
    if (bars) Object.defineProperty(layout, "md3Bars", { value: {
      auto: bars[1] === "1", headerLine: bars[2] === "1", footerLine: bars[3] === "1",
      headerFollowsText: bars[4] === "1", footerFollowsText: bars[5] === "1"
    } });
    var chapter = readTitleSplit(hints.find(function (s) { return s.indexOf("split-v1/") === 0; }), layout, schema);
    // Only restore settings which RED cannot express. If the user changed a
    // native RED value, let the edited value win over any round-trip hint.
    hints.forEach(function (hint) {
      var alpha = /^ink-v1\/(#[0-9A-F]{8})$/.exec(hint);
      if (alpha && layout.lineUnderlineColor === "#FF" + alpha[1].slice(3) &&
          layout.lineUnderlineOpacity === alphaPercent(alpha[1], 100)) {
        Object.defineProperty(layout, "md3UnderlineInk", { value:alpha[1], configurable:true });
      }
      var font = /^font-v1\/([01])\/(\d{1,3})\/([01])\/(\d{1,3})$/.exec(hint);
      if (font) Object.defineProperty(layout, "md3Font", { configurable:true, value:{
        relative:font[1] === "1" && !!layout.md3TitleLines,
        weight:+font[2], shared:font[3] === "1", footerSize:+font[4]
      } });
      var bar = /^empty-v1\/(Header|Footer)\/([012])\/(\d\d?)\/(\d\d?)\/(\d\d?)$/.exec(hint);
      if (bar && layout.md3Bars && !hasReedenStatus(layout, bar[1])) {
        var edge = bar[1].toLowerCase(), mode = +bar[2], codes = bar.slice(3).map(Number);
        if (mode <= (edge === "header" ? 2 : 1) && codes.every(function (n) { return n <= 20; })) {
          layout.md3Bars[edge] = { mode:mode, codes:codes };
        }
      }
    });
    if (chapter) Object.defineProperty(layout, "md3Split", { value:chapter });
    return { source: source, schema: schema, layout: layout, image: image };
  }
  function nativePitchNote(layout) {
    return "orange-pitch-v1/" + layout.fontSize + "/" + layout.lineSpacing;
  }
  function md3TitleLeading(config) {
    var extra = roundedLayoutValue(config.titleLineSpacingExtra, 12);
    return extra > 0 && extra <= 120 ? extra : 12;
  }
  function standardChapterSplit(cfg) {
    if (!cfg || Number(cfg.titleMode) === 2 || !Number(cfg.titleSegType)) return false;
    var flag = String(cfg.titleSegFlag || "").trim();
    if (Number(cfg.titleSegType) === 2) return /^[章节回卷集部篇幕话](?:\s*,\s*[章节回卷集部篇幕话])*$/.test(flag);
    return Number(cfg.titleSegType) === 3 && /^(?:[章节回卷集部篇幕话]|\[[章节回卷集部篇幕话]+\])$/.test(flag);
  }
  // A native numberTitle can represent common chapter markers. Its original
  // separator and fixed-count alternatives have no fields in Reeden.
  function titleSplitNote(cfg) {
    var split = md3TitleSegments(cfg);
    if (!split || Number(cfg.titleMode) === 2) return "";
    var flag = String(cfg.titleSegFlag || "");
    if (flag.length > 220) return "";
    return "|split-v1/" + [Number(cfg.titleSegType),roundedLayoutValue(cfg.titleSegDistance,4),split.scale,
      encodeURIComponent(JSON.stringify(flag))].join("/");
  }
  function readTitleSplit(note, layout, schema) {
    var parts = /^split-v1\/([123])\/(\d{1,4})\/([012](?:\.\d{1,8})?)\/([^/]{1,2200})$/.exec(note || "");
    if (!parts || !layout.md3TitleLines) return null;
    try {
      var flag = JSON.parse(decodeURIComponent(parts[4]));
      if (typeof flag !== "string" || flag.length > 220) return null;
      var cfg = {titleSegType:+parts[1], titleSegDistance:+parts[2], titleSegScaling:+parts[3], titleSegFlag:flag};
      var binding = schema && schema.boundTitleStyle;
      var dual = binding && binding.layout === "numberTitle" && binding.id === layout.titleStyleId;
      if (!!dual !== standardChapterSplit(cfg) || !md3TitleSegments(cfg)) return null;
      return cfg;
    } catch (_) { return null; }
  }
  function redLayoutNote(layout, options, night) {
    var note = options && options.nativeSpacing ? nativePitchNote(layout) : "";
    if (note && options.md3SystemTop) note += "/system-top/" + layout.headerPaddingTop;
    // RED has no separate subtitle leading. Preserve MD3's two values with
    // the layout, never in the displayed name or in a filename lookup.
    var src = options && options.md3Source;
    if (src) {
      note += "|title-v1/" + layout.txtTitleFontSizeDiff + "/" +
        md3TitleLeading(src) + "/" + roundedLayoutValue(src.titleLineSpacingSub, 12);
      // No native RED flags for the automatic status bar or 0.5dp dividers.
      // The latter change MD3's line distribution even on a plain background.
      var suffix = night ? "Night" : "";
      note += "|bars-v1/" + [!Number(src.headerMode), src.showHeaderLine === true, src.showFooterLine !== false,
        !src["tipHeaderColor" + suffix], !src["tipFooterColor" + suffix]].map(Number).join("");
      note += titleSplitNote(src);
      // RED can only represent whole percentages. Keep the lost byte when
      // rounding to 1% would change the original ARGB value on re-import.
      var tint = src["underlineColor" + suffix];
      if (tint != null && tint !== "") {
        var ink = readerArgb(tint);
        if (ink !== underlineArgb(layout.lineUnderlineColor, layout.lineUnderlineOpacity)) note += "|ink-v1/" + ink;
      }
      note += "|font-v1/" + [Number(md3UsesLegacyTitleSize(src)), roundedLayoutValue(src.textBold, 400),
        Number(src.applyHeaderStyle === true), roundedLayoutValue(src.footerFontSize, 12)].join("/");
      ["Header", "Footer"].forEach(function (prefix) {
        if (hasReedenStatus(layout, prefix)) return;
        var mode = roundedLayoutValue(src[prefix.toLowerCase() + "Mode"], 0);
        var codes = ["Left", "Middle", "Right"].map(function (side) {
          return roundedLayoutValue(src["tip" + prefix + side], 0);
        });
        note += "|empty-v1/" + prefix + "/" + mode + "/" + codes.join("/");
      });
    }
    return note;
  }

  function roundedLayoutValue(value, fallback) { return Math.round(number(value, fallback)); }
  function nonNegativeLayoutValue(value, fallback) { return Math.max(0, roundedLayoutValue(value, fallback)); }
  function preciseLayoutValue(value, fallback) { return Math.round(number(value, fallback) * 1000) / 1000; }
  // Android TextPaint uses descent - ascent + leading. Standalone exports
  // fall back to the default Roboto metrics (2400 units per 2048 em).
  var nativeLineRatio = (function () {
    if (typeof ConvertNative !== "undefined" && typeof ConvertNative.lineHeightRatio === "function") {
      var measured = Number(ConvertNative.lineHeightRatio());
      if (measured >= 0.8 && measured <= 2) return measured;
    }
    return 2400 / 2048;
  })();
  var subtitleBoundsRatio = (function () {
    if (typeof ConvertNative !== "undefined" && typeof ConvertNative.titleBoundsRatio === "function") {
      var measured = Number(ConvertNative.titleBoundsRatio());
      if (measured >= nativeLineRatio && measured <= 2) return measured;
    }
    return 2718 / 2048; // Android Roboto top to bottom when running without the bridge.
  })();
  function estimatedTextHeight(textSize) { return Math.max(0, number(textSize, 0) * nativeLineRatio); }
  function spacingScaleToExtra(textSize, scale) { return estimatedTextHeight(textSize) * number(scale, 0) / 10; }
  function spacingExtraToScale(textSize, extra) {
    var textHeight = estimatedTextHeight(textSize);
    return textHeight > 0 ? number(extra, 0) * 10 / textHeight : 0;
  }
  // Reeden adds a logical length to the font size for each baseline gap.
  // Legado stores tenths of a font line, with an additional paragraph gap.
  function reedenSize(layout) {
    var size = number(layout.fontSize, 17);
    return size > 0 ? size : 17;
  }
  function defaultSpacing(value) {
    return value == null || value === "" || number(value, -1) === -1;
  }
  function reedenLineSpacingToArchive(value, size, targetSize) {
    if (defaultSpacing(value)) return 12;
    size = number(size, 17);
    return preciseLayoutValue(spacingExtraToScale(targetSize || size, size + number(value, 10)), 12);
  }
  function archiveLineSpacingToReeden(value, size, options) {
    size = number(size, 17);
    return preciseLayoutValue(Math.max(0, spacingScaleToExtra(size, number(value, 12)) - size), 10);
  }
  function reedenParagraphSpacingToArchive(lineSpacing, paragraphSpacing, size) {
    if (defaultSpacing(paragraphSpacing)) return 5;
    var line = defaultSpacing(lineSpacing) ? estimatedTextHeight(size) * 1.2 - size : Number(lineSpacing);
    return preciseLayoutValue(spacingExtraToScale(number(size, 17), Math.max(0, number(paragraphSpacing, line) - line)), 0);
  }
  function archiveParagraphSpacingToReeden(lineSpacingExtra, paragraphSpacing, size, options) {
    size = number(size, 17);
    return preciseLayoutValue(archiveLineSpacingToReeden(lineSpacingExtra, size, options) + spacingScaleToExtra(size, paragraphSpacing), 18);
  }
  // Only the outer edges receive system insets. The space above a footer
  // belongs to the layout, even if the bottom navigation bar is visible.
  var readerInsets = (function () {
    var fallback = { top: 24, bottom: 0 };
    if (typeof ConvertNative === "undefined" || typeof ConvertNative.readerInsets !== "function") return fallback;
    try {
      var data = JSON.parse(ConvertNative.readerInsets());
      return { top: nonNegativeLayoutValue(data.top, fallback.top), bottom: nonNegativeLayoutValue(data.bottom, 0) };
    } catch (_) { return fallback; }
  })();
  function reedenPaddingToArchive(layout, headerVisible, footerVisible) {
    var header = layoutPadding(layout.headerPaddingTop, layout.headerPaddingRight, layout.headerPaddingBottom, layout.headerPaddingLeft);
    var footer = layoutPadding(layout.footerPaddingTop, layout.footerPaddingRight, layout.footerPaddingBottom, layout.footerPaddingLeft);
    var bodyLeft = number(layout.paddingLeft, 24);
    var bodyRight = number(layout.paddingRight, 24);
    if (headerVisible == null) headerVisible = reedenBarVisible(layout, "Header", header);
    if (footerVisible == null) footerVisible = reedenBarVisible(layout, "Footer", footer);
    if (headerVisible && layout.useTopSafeArea !== false) header.top += readerInsets.top;
    if (footerVisible && layout.useBottomSafeArea !== false) {
      footer.bottom += readerInsets.bottom;
    }
    // Reeden's header and footer are inside the horizontal text insets.
    // Values can be negative, for example to align an icon with the screen.
    [header, footer].forEach(function (bar) {
      bar.left = Math.max(0, bodyLeft + bar.left);
      bar.right = Math.max(0, bodyRight + bar.right);
    });
    return { header: header, footer: footer };
  }
  function archivePageInsets(config, headerVisible, footerVisible) {
    var header = layoutPadding(config.headerPaddingTop, config.headerPaddingRight, config.headerPaddingBottom, config.headerPaddingLeft);
    var footer = layoutPadding(config.footerPaddingTop, config.footerPaddingRight, config.footerPaddingBottom, config.footerPaddingLeft);
    if (headerVisible == null) headerVisible = Number(config.headerMode) !== 2 && (Number(config.headerMode) === 1 || hasArchiveStatus(config, "Header") || header.top !== 0 || header.bottom !== 0);
    if (footerVisible == null) footerVisible = Number(config.footerMode) !== 1 && (hasArchiveStatus(config, "Footer") || footer.top !== 0 || footer.bottom !== 0 || config.footerMode == null || Number(config.footerMode) === 0);
    // Small margins already fit within the reference insets. Avoid negative
    // padding and disable the corresponding inset instead of subtracting it twice.
    var useTop = headerVisible && header.top >= readerInsets.top;
    var useBottom = footerVisible && footer.bottom >= readerInsets.bottom;
    if (useTop) header.top -= readerInsets.top;
    if (useBottom) footer.bottom -= readerInsets.bottom;
    return { header: header, footer: footer, useTopSafeArea: useTop, useBottomSafeArea: useBottom };
  }
  function archivePaddingToReeden(config, headerVisible, footerVisible) {
    var pads = archivePageInsets(config, headerVisible, footerVisible);
    var header = pads.header, footer = pads.footer;
    var bodyLeft = number(config.paddingLeft, 0), bodyRight = number(config.paddingRight, 0);
    header.left = config.headerPaddingLeft == null ? 0 : header.left - bodyLeft;
    header.right = config.headerPaddingRight == null ? 0 : header.right - bodyRight;
    footer.left = config.footerPaddingLeft == null ? 0 : footer.left - bodyLeft;
    footer.right = config.footerPaddingRight == null ? 0 : footer.right - bodyRight;
    return pads;
  }
  function applyLayoutCalibration(config, options, targetFormat) {
    var calibration = options && options.layoutCalibration;
    if (!config || !calibration || calibration.targetFormat !== targetFormat || !calibration.values) return config;
    var values = calibration.values;
    function provided(key) {
      return values[key] != null && String(values[key]).trim() !== "" && Number.isFinite(Number(values[key]));
    }
    if (targetFormat === "archive" || targetFormat === "md3") {
      if (provided("lineSpacingExtra")) config.lineSpacingExtra = Number(values.lineSpacingExtra);
      if (provided("paragraphSpacing")) config.paragraphSpacing = Number(values.paragraphSpacing);
    } else if (targetFormat === "reeden") {
      if (provided("lineSpacing")) config.lineSpacing = preciseLayoutValue(values.lineSpacing, config.lineSpacing);
      if (provided("paragraphSpacing")) config.paragraphSpacing = preciseLayoutValue(values.paragraphSpacing, config.paragraphSpacing);
    }
    return config;
  }
  function normalizeReaderSpacing(config, options, format) {
    applyLayoutCalibration(config, options, format);
    // Both Legado variants deserialize these fields as integers. Zero is valid.
    config.lineSpacingExtra = Math.min(120, nonNegativeLayoutValue(config.lineSpacingExtra, 12));
    config.paragraphSpacing = Math.min(120, nonNegativeLayoutValue(config.paragraphSpacing, 2));
    return config;
  }
  function readerWeight(value, fallback) {
    var weight = number(value, 0);
    if (weight === 1) return 700;
    if (weight === 2) return 300;
    return weight > 0 ? Math.min(900, Math.max(100, Math.round(weight))) : fallback;
  }
  function reedenIndent(indent) {
    if (indent == null) return "defaults";
    if (!indent) return "none";
    return indent === "\u3000" ? "single" : "defaults";
  }
  function readerIndent(indent) {
    return indent === "none" ? "" : (indent === "single" ? "\u3000" : "\u3000\u3000");
  }
  function layoutPadding(top, right, bottom, left) {
    return { top: number(top, 0), right: number(right, 0), bottom: number(bottom, 0), left: number(left, 0) };
  }
  function hasStatusValue(value) { return value != null && value !== "" && value !== "none" && Number(value) !== 0; }
  function hasArchiveStatus(config, prefix) {
    return hasStatusValue(config["tip" + prefix + "Left"]) || hasStatusValue(config["tip" + prefix + "Middle"]) || hasStatusValue(config["tip" + prefix + "Right"]);
  }
  function hasReedenStatus(layout, prefix) {
    return slotNames.some(function (side) {
      var slot = redSlot(layout, prefix, side);
      return slot.type === "custom" ? Boolean(slot.text.trim()) : hasStatusValue(slot.type);
    });
  }
  function reedenBarVisible(layout, prefix, padding) {
    if (hasReedenStatus(layout, prefix)) return true;
    var empty = layout.md3Bars && layout.md3Bars[prefix.toLowerCase()];
    if (empty) return empty.mode !== (prefix === "Header" ? 2 : 1);
    var explicitlyEmpty = ["Left", "Center", "Right"].every(function (slot) {
      return layout["statusItemType" + prefix + slot] === "none";
    });
    return !explicitlyEmpty && (padding.top !== 0 || padding.bottom !== 0);
  }
  function hasReadingoStatus(config, prefix) {
    var key = prefix.toLowerCase();
    return hasStatusValue(config[key + "Left"]) || hasStatusValue(config[key + "Center"]) || hasStatusValue(config[key + "Right"]);
  }
  function physicalSection(visible, fontSize, padding, reserved) {
    return { visible: Boolean(visible), fontSizeSp: number(fontSize, 12), paddingDp: padding, reservedDp: Boolean(visible) ? number(reserved, 0) : 0 };
  }
  function physicalLayoutFromArchive(config) {
    config = config || {};
    var textSize = number(config.textSize, 17);
    var headerPadding = layoutPadding(config.headerPaddingTop, config.headerPaddingRight, config.headerPaddingBottom, config.headerPaddingLeft);
    var footerPadding = layoutPadding(config.footerPaddingTop, config.footerPaddingRight, config.footerPaddingBottom, config.footerPaddingLeft);
    var headerVisible = Number(config.headerMode) !== 2 && (Number(config.headerMode) === 1 || hasArchiveStatus(config, "Header") || headerPadding.top !== 0 || headerPadding.bottom !== 0);
    var footerVisible = Number(config.footerMode) !== 1 && (hasArchiveStatus(config, "Footer") || footerPadding.top !== 0 || footerPadding.bottom !== 0 || config.footerMode == null || Number(config.footerMode) === 0);
    return {
      textSizeSp: textSize,
      letterSpacingEm: number(config.letterSpacing, 0),
      normalLineExtraDp: spacingScaleToExtra(textSize, number(config.lineSpacingExtra, 12) - 10),
      paragraphEndExtraDp: spacingScaleToExtra(textSize, config.paragraphSpacing),
      bodyPaddingDp: layoutPadding(config.paddingTop, config.paddingRight, config.paddingBottom, config.paddingLeft),
      header: physicalSection(headerVisible, config.headerFontSize, headerPadding, headerPadding.top + headerPadding.bottom + estimatedTextHeight(number(config.headerFontSize, 12))),
      footer: physicalSection(footerVisible, config.footerFontSize, footerPadding, footerPadding.top + footerPadding.bottom + estimatedTextHeight(number(config.footerFontSize, 12)))
    };
  }
  function physicalLayoutFromReeden(layout) {
    layout = layout || {};
    var textSize = reedenSize(layout);
    var lineGap = defaultSpacing(layout.lineSpacing) ? estimatedTextHeight(textSize) * 1.2 - textSize : Number(layout.lineSpacing);
    var headerFontSize = number(layout.headerStatusBarFontSize != null ? layout.headerStatusBarFontSize : layout.statusBarFontSize, 12);
    var footerFontSize = number(layout.footerStatusBarFontSize != null ? layout.footerStatusBarFontSize : layout.statusBarFontSize, 12);
    var rawHeaderPadding = layoutPadding(layout.headerPaddingTop, layout.headerPaddingRight, layout.headerPaddingBottom, layout.headerPaddingLeft);
    var rawFooterPadding = layoutPadding(layout.footerPaddingTop, layout.footerPaddingRight, layout.footerPaddingBottom, layout.footerPaddingLeft);
    var headerVisible = reedenBarVisible(layout, "Header", rawHeaderPadding);
    var footerVisible = reedenBarVisible(layout, "Footer", rawFooterPadding);
    var renderedPadding = reedenPaddingToArchive(layout, headerVisible, footerVisible);
    var headerPadding = renderedPadding.header;
    var footerPadding = renderedPadding.footer;
    return {
      textSizeSp: textSize,
      letterSpacingEm: !defaultSpacing(layout.letterSpacing) && textSize > 0 ? number(layout.letterSpacing, 0) / textSize : 0,
      normalLineExtraDp: textSize + lineGap - estimatedTextHeight(textSize),
      paragraphEndExtraDp: defaultSpacing(layout.paragraphSpacing) ? estimatedTextHeight(textSize) * 0.2 : Math.max(0, Number(layout.paragraphSpacing) - lineGap),
      bodyPaddingDp: layoutPadding(layout.contentPaddingTop != null ? layout.contentPaddingTop : layout.paddingTop, layout.paddingRight, layout.contentPaddingBottom != null ? layout.contentPaddingBottom : layout.paddingBottom, layout.paddingLeft),
      header: physicalSection(headerVisible, headerFontSize, headerPadding, headerPadding.top + headerPadding.bottom + estimatedTextHeight(headerFontSize)),
      footer: physicalSection(footerVisible, footerFontSize, footerPadding, footerPadding.top + footerPadding.bottom + estimatedTextHeight(footerFontSize))
    };
  }
  // Readingo 1.61 measured baseline pitch at 28, 36 and 43sp.
  // Both body and title store a gap in addition to this base pitch.
  var readingoRowRatio = 1.1;
  function alignReadingoBox(rg, md3, toReadingo) {
    var body = number(rg.fontSize, 17);
    var title = number(rg.chapterTitleFontSize, body);
    // Readingo advances a cell after every glyph. MD3 only inserts spaces
    // between adjacent glyphs. Balance the edge difference on both sides.
    var edge = Math.round((number(rg.charSpace, 1) - 1) * body / 2);
    // A status row consumes the measured line box in MD3 but its nominal
    // size in Readingo. The gap faces the body, not the outer screen edge.
    function barExtra(key) {
      if (!hasReadingoStatus(rg, key)) return 0;
      var size = number(rg[key.toLowerCase() + "FontSize"], 12);
      return Math.round(estimatedTextHeight(size) - size);
    }
    if (toReadingo) {
      rg.leftPadding = Math.max(0, rg.leftPadding - edge);
      rg.rightPadding = Math.max(0, rg.rightPadding - edge);
      rg.topPadding = Math.max(0, rg.topPadding + barExtra("Header"));
      rg.bottomPadding = Math.max(0, rg.bottomPadding + barExtra("Footer"));
      if (Number(md3.headerMode) === 1 && hasReadingoStatus(rg, "Header")) {
        rg.headerOffset = nonNegativeLayoutValue(md3.headerPaddingTop, rg.headerOffset);
      }
    } else {
      md3.paddingLeft = Math.max(0, md3.paddingLeft + edge);
      md3.paddingRight = Math.max(0, md3.paddingRight + edge);
      md3.paddingTop = Math.max(0, md3.paddingTop - barExtra("Header"));
      md3.paddingBottom = Math.max(0, md3.paddingBottom - barExtra("Footer"));
    }
    if (Number(md3.titleMode) === 2 || title <= 0) return;
    // Native MD3 advances one last heading row plus a title-sized paragraph
    // gap. Readingo ends at the last ink box and adds its paragraph padding.
    var titleAdvance = (md3TitleLeading(md3) + number(md3.paragraphSpacing, 2)) / 10;
    var mdGap = nativeLineRatio * (title * (titleAdvance - .5) + body / 2);
    var rgGap = readingoRowRatio * (title + body) / 2 + number(rg.paraPadding, number(rg.linePadding, 10));
    var correction = Math.round(mdGap - rgGap);
    if (toReadingo) rg.chapterTitleBottomSpacing = Math.max(0, rg.chapterTitleBottomSpacing + correction);
    else md3.titleBottomSpacing = Math.max(0, md3.titleBottomSpacing - correction);
  }
  function physicalLayoutFromReadingo(config) {
    config = config || {};
    var textSize = number(config.fontSize, 17);
    var line = number(config.linePadding, 10);
    var para = number(config.paraPadding, line);
    var headerFontSize = number(config.headerFontSize, 12);
    var footerFontSize = number(config.footerFontSize, 12);
    var headerVisible = hasReadingoStatus(config, "Header");
    var footerVisible = hasReadingoStatus(config, "Footer");
    var headerOffset = headerVisible ? number(config.headerOffset, 0) : 0;
    var footerOffset = footerVisible ? number(config.footerOffset, 0) : 0;
    return {
      textSizeSp: textSize,
      letterSpacingEm: number(config.charSpace, 1) - 1,
      normalLineExtraDp: textSize * readingoRowRatio + line - estimatedTextHeight(textSize),
      paragraphEndExtraDp: Math.max(0, para - line),
      bodyPaddingDp: layoutPadding(config.topPadding, config.rightPadding, config.bottomPadding, config.leftPadding),
      header: physicalSection(headerVisible, headerFontSize, layoutPadding(headerOffset, config.headerPaddingRight, 0, config.headerPaddingLeft), headerOffset + headerFontSize),
      footer: physicalSection(footerVisible, footerFontSize, layoutPadding(0, config.footerPaddingRight, footerOffset, config.footerPaddingLeft), footerOffset + footerFontSize)
    };
  }
  function verticalPaddingForTarget(section, targetFontSize, position) {
    var padding = section && section.paddingDp || layoutPadding(0, 0, 0, 0);
    if (!section || !section.visible) return layoutPadding(0, padding.right, 0, padding.left);
    var targetTotal = number(section.reservedDp, 0) - estimatedTextHeight(targetFontSize);
    var correction = targetTotal - padding.top - padding.bottom;
    return position === "header"
      ? layoutPadding(padding.top, padding.right, padding.bottom + correction, padding.left)
      : layoutPadding(padding.top + correction, padding.right, padding.bottom, padding.left);
  }
  function archiveTitleSizeDiff(config) {
    return number(config && config.titleSize, 0);
  }
  function md3UsesLegacyTitleSize(config) {
    return config && typeof config.titleSizeRelative === "boolean" ? config.titleSizeRelative : number(config && config.titleSize, 20) < 8;
  }
  function md3TitleSizeDiff(config) {
    var textSize = number(config && config.textSize, 17);
    var titleSize = number(config && config.titleSize, 20);
    return md3UsesLegacyTitleSize(config) ? titleSize : titleSize - textSize;
  }
  function md3AbsoluteTitleSize(config) {
    var textSize = number(config && config.textSize, 17);
    var titleSize = number(config && config.titleSize, 20);
    return md3UsesLegacyTitleSize(config) ? textSize + titleSize : titleSize;
  }
  // These indices do not share a namespace. Archive 4/5 = none/linked
  // cover, while MD3 4/5 = fade/none. RED stores the transition by name.
  var archiveTurns = ["cover","slide","simulation","scroll","none","coverStack"];
  var md3Turns = ["cover","slide","simulation","scroll","fadeIn","none","simulationBessel","simulation","slideHorizontal"];
  function readerTurn(config, md3) {
    return (md3 ? md3Turns : archiveTurns)[Number(config.pageAnim)] || "cover";
  }
  function nativeTurn(type, md3) {
    switch (type) {
      case "cover": return 0;
      case "coverStack": return md3 ? 0 : 5;
      case "slide": case "slideHorizontal": return 1;
      case "scroll": return 3;
      case "fadeIn": return 4;
      case "none": return md3 ? 5 : 4;
      default: return 2;
    }
  }
  function mapPageTurns(config, toMd3) {
    ["pageAnim","pageAnimEInk"].forEach(function (field) {
      if (config[field] == null) return;
      var type = (toMd3 ? archiveTurns : md3Turns)[Number(config[field])];
      if (type) config[field] = nativeTurn(type, toMd3);
    });
  }
  function archiveReadConfigToMd3(config, fromRed) {
    var result = Object.assign({}, config || {});
    if (!fromRed) mapPageTurns(result, true);
    var textSize = number(result.textSize, 17);
    if (!(fromRed && result.titleSizeRelative === true)) {
      result.titleSize = Math.max(1, roundedLayoutValue(textSize + archiveTitleSizeDiff(result), 20));
      result.titleSizeRelative = false;
    }
    if (result.underlineMode != null) {
      result.underline = Number(result.underlineMode) > 0;
      result.dottedLine = Number(result.underlineMode) === 2;
      result.underlineHeight = Math.max(1, roundedLayoutValue(result.underlineStrokeWidth, 1));
      result.dottedBase = Math.max(1, roundedLayoutValue(result.underlineDashLength, 6));
    }
    return result;
  }
  function md3ReadConfigToArchive(config) {
    var result = Object.assign({}, config || {});
    mapPageTurns(result, false);
    result.titleSize = roundedLayoutValue(md3TitleSizeDiff(result), 0);
    delete result.titleSizeRelative;
    if (result.underline != null) {
      result.underlineMode = result.underline ? (result.dottedLine ? 2 : 1) : 0;
      result.underlineStrokeWidth = number(result.underlineHeight, 1);
      result.underlineDashLength = number(result.dottedBase, 6);
    }
    delete result.underline;
    delete result.dottedLine;
    delete result.underlineHeight;
    delete result.dottedBase;
    return result;
  }
  function reedenLayoutSignature(layout) {
    var keys = ["fontSize", "letterSpacing", "lineSpacing", "paragraphSpacing", "paragraphIndent", "txtTitleFontSizeDiff", "contentPaddingTop", "contentPaddingBottom", "paddingLeft", "paddingRight", "headerPaddingTop", "headerPaddingBottom", "headerPaddingLeft", "headerPaddingRight", "footerPaddingTop", "footerPaddingBottom", "footerPaddingLeft", "footerPaddingRight", "titleFontSizeDiff", "titlePaddingBottom", "titleMarginTop", "titleAlign", "turnPageType"];
    var result = {};
    keys.forEach(function (key) { if (layout && layout[key] != null) result[key] = Math.round(number(layout[key], layout[key]) * 1000) / 1000 || layout[key]; });
    return JSON.stringify(result);
  }

  // Reeden has no separate color field on the reader schema. Its native
  // single-title binding is understood by the app and survives re-export.
  function bindReaderTitle(layout, title, text, name, hidden, split, explicitInk, typography) {
    var css = hidden ? "display: none;" : (typography || "");
    if (title && (explicitInk || readerArgb(title) !== readerArgb(text))) {
      var cssColor = readerCssColor(title, null);
      if (cssColor && cssColor !== "transparent") css += "color: " + cssColor + ";";
    }
    if (!css && !split) return null;
    layout.titleStyleId = makeReedenId();
    var binding = { id: layout.titleStyleId, name: name, layout: "single", containerCss: "", numberCss: "", titleCss: css };
    if (split) {
      var size = Math.max(1, reedenSize(layout) + number(layout.txtTitleFontSizeDiff,0));
      var align = layout.titleAlign === "center" ? "center" : "left";
      var common = css + " display: block; text-align: " + align + ";";
      binding.layout = "numberTitle";
      // Reeden 2.0 inserts a whole blank paragraph if the outer block
      // declares margins. Pad the two actual text runs, once, instead.
      binding.containerCss = "display: block; text-align: " + align + ";";
      binding.numberCss = common + " font-size: " + size + "px; margin-bottom: " + preciseLayoutValue(split.gap * size,0) + "px;" +
        (layout.titleMarginTop > 0 ? " padding-top: " + layout.titleMarginTop + "px;" : "");
      binding.titleCss = common + " font-size: " + preciseLayoutValue(size * split.scale,size) + "px;" +
        (layout.titlePaddingBottom > 0 ? " padding-bottom: " + layout.titlePaddingBottom + "px;" : "");
    }
    return binding;
  }
  // Native layouts have only one title. Prefer the title text over the
  // chapter-number badge. Keep explicit zero margins and CSS units.
  function nativeTitleMetrics(layout, schema) {
    var binding = schema && schema.boundTitleStyle || {};
    var title = parseReedenCss(binding.titleCss || "");
    var box = parseReedenCss(binding.containerCss || "");
    var size = reedenSize(layout);
    var cssSize = parseCssLengthPx(title["font-size"] || box["font-size"], size);
    if (layout.md3Split && binding.layout === "numberTitle") {
      var first = parseReedenCss(binding.numberCss || "");
      cssSize = parseCssLengthPx(first["font-size"], size) || cssSize;
    }
    var rawWeight = title["font-weight"] || box["font-weight"];
    var weight = ({ normal:400, bold:700 })[rawWeight] || Number(rawWeight);
    var inherited = layout.titleBoldEnabled ? number(layout.titleFontBold, 7) * 100 : 0;
    function edge(key, fallback) {
      var margin = parseCssLengthPx(box[key] ?? title[key], size);
      return Math.max(0, Math.round(margin == null ? fallback : margin));
    }
    var actualSize = Math.max(1, cssSize > 0 ? cssSize : size + number(layout.txtTitleFontSizeDiff ?? layout.titleFontSizeDiff, 0));
    var rawHeight = title["line-height"] || box["line-height"];
    var line = Number(rawHeight);
    if (!Number.isFinite(line)) line = parseCssLengthPx(rawHeight, actualSize) / actualSize;
    var tracking = parseCssLengthPx(title["letter-spacing"] || box["letter-spacing"], actualSize);
    return {
      size: actualSize,
      lineHeight: line > 0 && line <= 12 ? line : null,
      tracking: tracking == null ? null : tracking / actualSize,
      weight: Math.round(weight >= 100 && weight <= 900 ? weight : inherited),
      top: edge("margin-top", number(layout.titleMarginTop, 0)),
      bottom: edge("margin-bottom", number(layout.titlePaddingBottom, 20)),
      hidden: title.display === "none" || box.display === "none"
    };
  }
  function reedenTitleColor(schema, themeMode) {
    var style = schema && schema.boundTitleStyle;
    if (!style) return null;
    var palette = reedenHighlightPalette(themeMode, schema, schema.themeMode === "dark");
    return resolveReedenColor(parseReedenCss(style.titleCss || "").color, palette) ||
      resolveReedenColor(parseReedenCss(style.containerCss || "").color, palette);
  }
  function nativeReaderColor(color, fallback) {
    // The native readers parse #AARRGGBB, whereas the WebView uses CSS.
    var argb = readerArgb(color, fallback);
    return argb.replace(/^#FF/i, "#");
  }
  function resolvedReedenTitleAlign(layout, schema) {
    var bts = schema && schema.boundTitleStyle;
    if (bts && typeof bts === "object") {
      var cssList = [bts.titleCss, bts.containerCss, bts.numberCss];
      for (var i = 0; i < cssList.length; i += 1) {
        if (!cssList[i]) continue;
        var parsedCss = parseReedenCss(String(cssList[i]));
        var align = String(parsedCss["text-align"] || "").trim().toLowerCase();
        if (align === "center" || align === "right" || align === "left") return align;
      }
    }
    var explicit = String(layout && layout.titleAlign || "").trim().toLowerCase();
    if (explicit === "center" || explicit === "right" || explicit === "left") return explicit;
    return "left";
  }

  async function buildArchiveLayout(parsed, warnings, options) {
    var output = new JSZip();
    var day = await loadReedenReaderMode(parsed, false, warnings);
    var night = await loadReedenReaderMode(parsed, true, warnings);
    var primary = day && day.schema ? day : (night || day);
    var schema = primary && primary.schema;
    var layout = primary ? primary.layout : {};
    var md3Bridge = Boolean(options && options.md3Bridge);
    if (!schema) warnings.push("源主题缺少阅读排版，已生成默认排版。");
    else if (!day?.schema || !night?.schema) {
      warnings.push("源包只有一套阅读配色，已将背景和文字颜色同时用于日间和夜间。");
      if (!day?.schema) day = primary;
      if (!night?.schema) night = primary;
    }
    if (day && night && day.schema && night.schema && reedenLayoutSignature(day.layout) !== reedenLayoutSignature(night.layout)) warnings.push("源主题日夜排版不同，目标格式共用一套排版，已保留日间排版。");
    var name = safeName(schema && schema.name || parsed.theme.name || "Reeden Reading Layout");
    for (var isNight of [false, true]) {
      var entry = isNight ? night : day;
      if (!entry || !entry.image || entry.imageName) continue;
      entry.imageName = "reader_bg_" + (isNight ? "night" : "day") + "_" + Date.now() + "." + detectImageExtension(entry.image, "bg.img");
      output.file(entry.imageName, entry.image);
    }
    var daySchema = day && day.schema || {};
    var nightSchema = night && night.schema || {};
    var reedenTextSize = reedenSize(layout);
    var archiveTextSize = Math.max(8, roundedLayoutValue(reedenTextSize, 17));
    var physicalLayout = physicalLayoutFromReeden(layout);
    var archivePadding = reedenPaddingToArchive(layout, physicalLayout.header.visible, physicalLayout.footer.visible);
    // MD3 already places the visible header below the Android status bar.
    // Imported native layouts retain their original inset accounting.
    var md3SystemTop = options && options.md3Bridge && (!layout.hasInsetHint || layout.md3SystemTop) &&
        physicalLayout.header.visible && layout.useTopSafeArea !== false;
    if (md3SystemTop) {
      archivePadding.header.top = roundedLayoutValue(layout.headerPaddingTop, 0);
    }
    if (options && options.md3Bridge && physicalLayout.header.visible && archivePadding.header.top < 0) {
      // A negative outer offset paints the MD3 header on top of Android's
      // clock. Keep the signed total by reducing the gap below it instead.
      var lift = -archivePadding.header.top;
      archivePadding.header.top = 0;
      // A large header gap over an image can contain a painted toolbar.
      // Leave two text sizes in that existing gap for the artwork.
      var toolbar = (day && day.image || night && night.image) && archivePadding.header.bottom >= 2 * archiveTextSize;
      var clearance = toolbar ? 2 * archiveTextSize : 0;
      archivePadding.header.bottom = Math.max(clearance, archivePadding.header.bottom - lift);
      warnings.push("MD3 页眉上边距为负，已改为缩短页眉下方留白，避免与系统状态栏重叠。");
    }
    var archiveHeaderPadding = archivePadding.header;
    var archiveFooterPadding = archivePadding.footer;
    var titleMetrics = nativeTitleMetrics(layout, schema);
    var targetTitleSizeDiff = roundedLayoutValue(titleMetrics.size, archiveTextSize) - archiveTextSize;
    var resolvedTitleAlign = resolvedReedenTitleAlign(layout, schema);
    var readConfig = {
      bgAlpha: Math.round(number((day && day.image ? daySchema : night && night.image ? nightSchema : schema || {}).backgroundImageOpacity, 1) * 100),
      bgStr: day ? (day.imageName ? ARCHIVE_BG_ROOT + day.imageName : (daySchema.backgroundColor ? stripAlpha(daySchema.backgroundColor, "#FFFFFF") : "")) : "",
      bgStrEInk: "#FFFFFF",
      bgStrNight: night ? (night.imageName ? ARCHIVE_BG_ROOT + night.imageName : (nightSchema.backgroundColor ? stripAlpha(nightSchema.backgroundColor, "#000000") : "")) : "",
      bgType: day && day.imageName ? 2 : 0, bgTypeEInk: 0, bgTypeNight: night && night.imageName ? 2 : 0,
      darkStatusIcon: brightness(daySchema.backgroundColor || "#FFFFFF") > 145,
      darkStatusIconEInk: true, darkStatusIconNight: brightness(nightSchema.backgroundColor || "#000000") > 145, footerMode: 0,
      footerPaddingBottom: roundedLayoutValue(archiveFooterPadding.bottom, 0), footerPaddingLeft: roundedLayoutValue(archiveFooterPadding.left, 0),
      footerPaddingRight: roundedLayoutValue(archiveFooterPadding.right, 0), footerPaddingTop: roundedLayoutValue(archiveFooterPadding.top, 0),
      headerMode: physicalLayout.header.visible ? 1 : 2, headerPaddingBottom: roundedLayoutValue(archiveHeaderPadding.bottom, 0), headerPaddingLeft: roundedLayoutValue(archiveHeaderPadding.left, 0),
      headerPaddingRight: roundedLayoutValue(archiveHeaderPadding.right, 0), headerPaddingTop: roundedLayoutValue(archiveHeaderPadding.top, 0),
      letterSpacing: preciseLayoutValue(physicalLayout.letterSpacingEm, 0),
      lineSpacingExtra: reedenLineSpacingToArchive(layout.lineSpacing, reedenTextSize, archiveTextSize), name: name,
      paddingBottom: nonNegativeLayoutValue(physicalLayout.bodyPaddingDp.bottom, 16),
      paddingLeft: nonNegativeLayoutValue(physicalLayout.bodyPaddingDp.left, 24), paddingRight: nonNegativeLayoutValue(physicalLayout.bodyPaddingDp.right, 24),
      paddingTop: nonNegativeLayoutValue(physicalLayout.bodyPaddingDp.top, 16),
      pageAnim: nativeTurn(layout.turnPageType, md3Bridge), pageAnimEInk: md3Bridge ? 5 : 4,
      paperEffect: false, paperInkStrength: 0, paragraphIndent: readerIndent(layout.paragraphIndent),
      paragraphSpacing: reedenParagraphSpacingToArchive(layout.lineSpacing, layout.paragraphSpacing, archiveTextSize),
      readScrollFollowBackground: false, readScrollFollowBackgroundEInk: false, readScrollFollowBackgroundNight: false,
      showFooterLine: false, showHeaderLine: false,
      textAccentColor: daySchema.primaryColor ? nativeReaderColor(daySchema.primaryColor, "#315F4C") : "", textAccentColorEInk: "#000000",
      textAccentColorNight: nightSchema.primaryColor ? nativeReaderColor(nightSchema.primaryColor, "#FE4D55") : "",
      textBold: Math.max(100, Math.min(900, roundedLayoutValue(number(layout.textFontWeight, 4) * 100, 400))),
      textColor: daySchema.textColor ? nativeReaderColor(daySchema.textColor, "#303030") : "#303030", textColorEInk: "#000000",
      textColorNight: nightSchema.textColor ? nativeReaderColor(nightSchema.textColor, "#ADADAD") : "#ADADAD", textSize: archiveTextSize,
      tipColor: 0, tipDividerColor: -1, titleBottomSpacing: titleMetrics.bottom,
      titleBold: titleMetrics.weight,
      titleMode: titleMetrics.hidden ? 2 : resolvedTitleAlign === "center" ? 1 : 0,
      titleSize: targetTitleSizeDiff,
      titleTopSpacing: titleMetrics.top, underlineDashLength: preciseLayoutValue(layout.lineUnderlineDashLength, 6),
      underlineMode: ({ solid: 1, dashed: 2, dotted: 2 })[layout.lineUnderlineStyle] || 0,
      underlineStrokeWidth: preciseLayoutValue(layout.lineUnderlineHeight, 1),
      headerFontSize: roundedLayoutValue(physicalLayout.header.fontSizeSp, 12),
      footerFontSize: roundedLayoutValue(physicalLayout.footer.fontSizeSp, 12),
    };
    writeNativeSlots(layout, readConfig, md3Bridge, warnings);
    if (md3Bridge) {
      // Keep the same text area on illustrated pages. Move the footer label
      // above a large reserved strip instead of putting it over the artwork.
      if (primary && primary.image && physicalLayout.footer.visible && readConfig.footerPaddingTop >= archiveTextSize * 4 &&
          readConfig.footerPaddingBottom < archiveTextSize && !layout.footerPaddingLeft && !layout.footerPaddingRight) {
        var shift = Math.round(readConfig.footerPaddingTop * 0.8);
        readConfig.footerPaddingTop -= shift;
        readConfig.footerPaddingBottom += shift;
        warnings.push("已将页脚文字移至底部插图预留区上方，正文区域高度保持不变。");
      }
      if (layout.letterSpacing === -1 && layout.lineSpacing === -1 && layout.paragraphSpacing === -1) readConfig.letterSpacing = 0;
      if (!options || options.includeHighlights !== false) {
        extractSchemaHighlightRules(schema).some(function (entry) {
          var rule = entry.rule;
          if (!(rule.titleOnly || rule.target === "title") || String(rule.keyword || "").trim()) return false;
          var style = parseReedenCss(ruleStyle(rule));
          if (!style["reeden-background-nine-slice"]) return false;
          if (options.nativeSpacing && parseCssLengthPx(style["padding-top"], archiveTextSize) >= archiveTextSize*2) {
            readConfig.titleTopSpacing = Math.max(0, readConfig.titleTopSpacing);
          }
          if (style["text-align"] !== "center") return false;
          readConfig.titleMode = 1;
          readConfig.titleTopSpacing = Math.max(0, readConfig.titleTopSpacing);
          return true;
        });
      }
    }
    [daySchema, nightSchema].forEach(function (colors, mode) {
      var suffix = mode ? "Night" : "";
      if (md3Bridge && (colors.primaryColor || colors.textColor)) {
        var ink = colors.primaryColor || colors.textColor;
        if (colors.backgroundColor && colors.textColor && Math.abs(brightness(ink)-brightness(colors.backgroundColor)) < 65) ink = colors.textColor;
        readConfig["tipHeaderColor" + suffix] = readConfig["tipFooterColor" + suffix] = colorToSignedInt(ink);
      }
      if (md3Bridge) {
        var titleColor = reedenTitleColor(colors, parsed.theme[mode ? "dark" : "light"]);
        if (titleColor) readConfig["titleColor" + suffix] = colorToSignedInt(titleColor);
      }
      if (colors.headerStatusBarFontColor) readConfig["tipHeaderColor" + suffix] = colorToSignedInt(colors.headerStatusBarFontColor);
      if (colors.footerStatusBarFontColor) readConfig["tipFooterColor" + suffix] = colorToSignedInt(colors.footerStatusBarFontColor);
      var barHints = (mode ? night : day)?.layout?.md3Bars;
      if (md3Bridge && barHints && colors.textColor) {
        ["header","footer"].forEach(function (bar) {
          var ink = colors[bar + "StatusBarFontColor"];
          if (barHints[bar + "FollowsText"] && ink && readerArgb(ink) === readerArgb(colors.textColor)) {
            readConfig["tip" + (bar === "header" ? "Header" : "Footer") + "Color" + suffix] = 0;
          }
        });
      }
    });
    if (titleMetrics.hidden) readConfig.titleMode = 2;
    readConfig.footerMode = physicalLayout.footer.visible ? 0 : 1;
    if (md3Bridge) {
      // RED bars are independent. Linking them by default silently replaces a
      // deliberately smaller footer with the header font in modern MD3 builds.
      var font = layout.md3Font;
      readConfig.applyHeaderStyle = !!(font && font.shared && readConfig.headerFontSize === readConfig.footerFontSize);
      if (readConfig.applyHeaderStyle && font.footerSize > 0 && font.footerSize <= 128) readConfig.footerFontSize = font.footerSize;
      if (font && font.relative && targetTitleSizeDiff === layout.txtTitleFontSizeDiff) readConfig.titleSizeRelative = true;
      if (font && font.weight <= 900 && Math.round(readerWeight(font.weight,400) / 100) === layout.textFontWeight) {
        readConfig.textBold = font.weight;
      }
    }
    if (md3Bridge && layout.md3Bars) {
      if (layout.md3Bars.auto && physicalLayout.header.visible) readConfig.headerMode = 0;
      readConfig.showHeaderLine = layout.md3Bars.headerLine;
      readConfig.showFooterLine = layout.md3Bars.footerLine;
      ["header", "footer"].forEach(function (bar) {
        var empty = layout.md3Bars[bar];
        if (!empty) return;
        readConfig[bar + "Mode"] = empty.mode;
        var prefix = bar === "header" ? "Header" : "Footer";
        ["Left", "Middle", "Right"].forEach(function (side, i) {
          readConfig["tip" + prefix + side] = empty.codes[i];
        });
      });
    }
    // MD3 drops both vertical paddings when a bar is hidden. Move its
    // reserved space to the body once, including any existing body margin.
    if (md3Bridge) {
      ["header", "footer"].forEach(function (bar) {
        if (physicalLayout[bar].visible || (layout.md3Bars && layout.md3Bars[bar])) return;
        var edge = bar === "header" ? "paddingTop" : "paddingBottom";
        var top = bar + "PaddingTop", bottom = bar + "PaddingBottom";
        var gap = Math.max(0, readConfig[top] + readConfig[bottom]);
        if (!gap) return;
        readConfig[edge] += gap;
        readConfig[top] = readConfig[bottom] = 0;
      });
    }
    if (!md3Bridge && Object.keys(layout).some(function (key) {
      return /^statusItemType/.test(key) && /^(pageInBook|pageInBookWithPercent|pageInChapterPercent|pageInChapterWithPercent|pageInBookWithRemainingInChapter)$/.test(layout[key]);
    })) warnings.push("普通排版仅能保留最接近的全书或章节进度字段，组合页码及进度条样式无法完整还原。");
    // Reeden measures baseline pitch from the logical font size, also
    // after re-export. reedenLineSpacingToArchive already accounts for this.
    if (md3Bridge && defaultSpacing(layout.paragraphSpacing)) readConfig.paragraphSpacing = 2;
    normalizeReaderSpacing(readConfig, options, "archive");
    if (md3Bridge) {
      readConfig.titleLineSpacingExtra = titleMetrics.lineHeight ?
        Math.max(1, Math.round(10 * titleMetrics.lineHeight / nativeLineRatio)) :
        layout.md3TitleLines ? layout.md3TitleLines.extra : readConfig.lineSpacingExtra;
      if (titleMetrics.tracking != null && Math.abs(titleMetrics.tracking - number(readConfig.letterSpacing, 0)) > .001) {
        warnings.push("MD3 标题和正文共用字距，已保留正文字距。独立标题字距可使用阅读模板。");
      }
      readConfig.titleLineSpacingSub = layout.md3TitleLines ? layout.md3TitleLines.sub : readConfig.lineSpacingExtra;
      if (options.nativeSpacing && parsed.readingo && schema) {
        var rg = parsed.readingo[schema.themeMode];
        if (rg) alignReadingoBox(rg, readConfig, false);
      }
      if (layout.md3Split) Object.assign(readConfig, layout.md3Split);
      // The ordinary Archive bridge carries underlineMode only. Without its
      // tint and alpha, MD3 falls back to Color.parseColor(textColor) and
      // paints an opaque rule across every line. Keep both modes separately.
      var dayRule = day && day.layout || {};
      var nightRule = night && night.layout || {};
      var dayUnderline = dayRule.md3UnderlineInk || underlineArgb(dayRule.lineUnderlineColor || (readConfig.underlineMode > 0 ? (daySchema.textColor || readConfig.textColor) : null), dayRule.lineUnderlineOpacity);
      var nightUnderline = nightRule.md3UnderlineInk || underlineArgb(nightRule.lineUnderlineColor || (readConfig.underlineMode > 0 ? (nightSchema.textColor || readConfig.textColorNight) : null), nightRule.lineUnderlineOpacity);
      if (dayUnderline) readConfig.underlineColor = dayUnderline;
      if (nightUnderline) readConfig.underlineColorNight = nightUnderline;
      // MD3 subtracts 10px from this preference when positioning the rule.
      var underlineRule = typeof dayRule.lineUnderlineOffset === "number" ? dayRule : nightRule;
      if (typeof underlineRule.lineUnderlineOffset === "number") readConfig.underlinePadding = Math.round(10 + underlineRule.lineUnderlineOffset);
      readConfig.underlineExtend = layout.lineUnderlineFullWidth === true;
    }
    output.file("readConfig.json", jsonText(readConfig), md3SystemTop ? {comment: md3TopNote(readConfig)} : {});
    if (!md3Bridge && [daySchema, nightSchema].some(function (mode) { return extractSchemaHighlightRules(mode).length > 0; })) {
      warnings.push("Archive 普通排版包无法显示 Reeden 绑定的高亮规则。如需保留高亮，请使用阅读模板包。");
    }
    if (layout.fontFamily || layout.titleFontFamily || layout.statusBarFontFamily) warnings.push("Reeden 字体字段只是本机资源 ID，.red 包内没有字体文件；目标阅读器将使用默认字体，除非手动把原字体加入排版 ZIP。");
    if (!md3Bridge && schema && (schema.boundTitleStyle || layout.titleStyleId)) {
      warnings.push("Archive 普通排版只能保留基础章节标题样式。独立字色、字距或装饰请改用阅读模板。");
    }
    if (resolvedTitleAlign === "right") warnings.push("目标排版不支持章节标题右对齐，已改为左对齐。");
    if (!md3Bridge && (physicalLayout.header.fontSizeSp !== 12 || physicalLayout.footer.fontSizeSp !== 12)) warnings.push("Archive 普通排版包的页眉和页脚字号固定，阅读模板包可保留自定义字号。");
    return { name: name, type: "layout", zip: output };
  }

  async function convertReedenToReeden(input, options) {
    var parsed = await loadReeden(input, options); var payload = await parsed.zip.generateAsync({ type: 'uint8array', compression: 'DEFLATE' }), output = new Uint8Array(4 + payload.length);
    output.set(RED_HEADER, 0); output.set(payload, 4);
    return { name: safeName(parsed.theme.name) + '.red', warnings: parsed.privateFormat ? (parsed.warnings || []) : [], files: [{ name: safeName(parsed.theme.name) + ' standard RED.red', bytes: output, mime: 'application/octet-stream', role: 'standard Reeden theme package' }] };
  }

  async function convertReedenToArchive(input, options) {
    var parsed = await loadReeden(input, options);
    /* YueMei: privateFormat reconstructed from plain assets is convertible */
    return archiveFromSchemas(parsed, options, [], false);
  }

  async function archiveFromSchemas(parsed, options, warnings, toMd3) {
    if (!hasMode(parsed.theme, false) && !hasMode(parsed.theme, true)) throw new Error("主题包中没有可用的日间或夜间配色。");
    var output = new JSZip();
    var components = [];
    var direct = [];
    var binding = { floatingBottomBarHideSearch: true, preset: "regular" };
    var navbarCount = 0;
    async function appendComponent(type, path, isNight, zip) {
      var descriptor = { isNight:isNight, path:path, type:type };
      components.push(descriptor);
      if (toMd3) direct.push(await readAppearanceComponent(descriptor, zip));
      else output.file(path, await generateThemeZip(zip));
    }
    for (var isNight of [false, true]) {
      var source = parsed.theme[modeKey(isNight)];
      var suffix = isNight ? "night" : "day";
      var bindingPrefix = isNight ? "night" : "day";
      if (!source) continue;
      var theme = await buildArchiveTheme(parsed, source, isNight, warnings);
      await appendComponent("THEME", "theme_" + suffix + ".zip", isNight, theme.zip);
      binding[bindingPrefix + "Theme"] = { dirName: theme.name, name: theme.name };

      var navbar = await buildArchiveNavbar(parsed, isNight);
      if (navbar) {
        await appendComponent("NAVIGATION_BAR", "navigation_bar_" + suffix + ".zip", isNight, navbar.zip);
        binding[bindingPrefix + "NavigationBar"] = { dirName: navbar.name, name: navbar.name };
        if (!navbarCount) binding.floatingBottomBarHideSearch = navbar.style.hideSearchInFloatingStyle;
        navbarCount += 1;
      }

      var cover = await buildArchiveCover(parsed, isNight);
      if (cover) {
        await appendComponent("COVER_COLLECTION", "cover_collection_" + suffix + ".zip", isNight, cover.zip);
        binding[bindingPrefix + "CoverCollection"] = { dirName: cover.id, name: cover.name };
      }
    }
    if (navbarCount && !toMd3) warnings.push("底栏图标已按入口映射，Archive 搜索沿用书架图标。");
    var appearance = { binding: binding, components: components, exportedAt: Date.now(), id: makeId(), name: safeName(parsed.theme.name), version: 1 };
    var useTemplate = !toMd3 && Boolean(options && options.layoutMode === "template");
    var layoutOutput = useTemplate
      ? await buildArchiveTemplateFromReeden(parsed, warnings, options)
      : await buildArchiveLayout(parsed, warnings, options);
    for (var splashMode of [false, true]) {
      var splashSource = parsed.theme[modeKey(splashMode)];
      if (splashSource && splashSource.customSplashId) warnings.push("目标阅读器不支持独立启动图，已跳过。");
      if (splashSource && splashSource.bookshelfCarouselImageUrls && splashSource.bookshelfCarouselImageUrls.length) warnings.push("目标阅读器不支持书架轮播背景，已跳过。");
    }
    if (toMd3) return { appearance: { appearance:appearance, components:direct }, layout:layoutOutput, warnings:warnings };
    output.file("appearance_kit.json", jsonText(appearance));
    var appearanceBytes = await generateThemeZip(output);
    if (!useTemplate) layoutOutput.bytes = await generateThemeZip(layoutOutput.zip);
    var result = {
      name: safeName(parsed.theme.name), warnings: Array.from(new Set(warnings)),
      files: [
        { name: safeName(parsed.theme.name) + " Archive \u5e94\u7528\u4e3b\u9898.zip", bytes: appearanceBytes, mime: "application/zip", role: "\u5e94\u7528\u4e3b\u9898" },
        useTemplate
          ? { name: safeName(layoutOutput.name) + " Archive \u9605\u8bfb\u6a21\u677f.zip", bytes: layoutOutput.bytes, mime: "application/zip", role: "\u9605\u8bfb\u6a21\u677f" }
          : { name: safeName(layoutOutput.name) + " Archive \u6392\u7248.zip", bytes: layoutOutput.bytes, mime: "application/zip", role: "\u9605\u8bfb\u6392\u7248" }
      ]
    };
    return result;
  }

  function defaultReedenLayout(config, hasBackground, options) {
    config = config || {};
    var textSize = number(config.textSize, 17);
    var textBold = readerWeight(config.textBold, 400);
    var titleBold = readerWeight(config.titleBold, 0);
    var physicalLayout = physicalLayoutFromArchive(config);
    var reedenPadding = archivePaddingToReeden(config, physicalLayout.header.visible, physicalLayout.footer.visible);
    if (options && options.md3SystemTop) {
      reedenPadding.header.top = roundedLayoutValue(config.headerPaddingTop, 0);
      reedenPadding.useTopSafeArea = true;
    }
    var reedenHeaderPadding = reedenPadding.header;
    var reedenFooterPadding = reedenPadding.footer;
    var layout = {
      letterSpacing: preciseLayoutValue(physicalLayout.letterSpacingEm * textSize, 0), lineSpacing: archiveLineSpacingToReeden(config.lineSpacingExtra, textSize, options),
      paragraphSpacing: archiveParagraphSpacingToReeden(config.lineSpacingExtra, config.paragraphSpacing, textSize, options), paragraphIndent: reedenIndent(config.paragraphIndent),
      titleAlign: Number(config.titleMode) === 1 ? "center" : "defaults",
      titleFontSizeDiff: archiveTitleSizeDiff(config), txtTitleFontSizeDiff: archiveTitleSizeDiff(config),
      titleBoldEnabled: titleBold > 0, titleFontBold: titleBold > 0 ? Math.max(1, Math.min(9, Math.round(titleBold / 100))) : 7, titleStyleId: null,
      titlePaddingBottom: number(config.titleBottomSpacing, 20), titleMarginTop: number(config.titleTopSpacing, 0),
      fontSize: textSize, fontBold: 1, textFontWeight: textBold > 0 ? Math.max(1, Math.min(9, Math.round(textBold / 100))) : 4,
      contentPaddingTop: number(physicalLayout.bodyPaddingDp.top, 16), contentPaddingBottom: number(physicalLayout.bodyPaddingDp.bottom, 16), contentAlign: "defaults", useColorSchemaLayout: true,
      bottomAlignment: Boolean(options && options.nativeSpacing && config.textBottomJustify !== false),
      doublePageType: "singlePage", autoDoublePageOnVertical: false, doublePageGap: 70, doublePageDividerWidth: 0,
      useLeftSafeArea: true, useRightSafeArea: true, pageFrameWidth: 1, pageFrameRadius: 0, pageFrameOpacity: 40,
      useTopSafeArea: reedenPadding.useTopSafeArea, useBottomSafeArea: reedenPadding.useBottomSafeArea,
      headerPaddingTop: preciseLayoutValue(reedenHeaderPadding.top, 0), headerPaddingBottom: preciseLayoutValue(reedenHeaderPadding.bottom, 0),
      headerPaddingLeft: preciseLayoutValue(reedenHeaderPadding.left, 0), headerPaddingRight: preciseLayoutValue(reedenHeaderPadding.right, 0),
      footerPaddingTop: preciseLayoutValue(reedenFooterPadding.top, 0), footerPaddingBottom: preciseLayoutValue(reedenFooterPadding.bottom, 0),
      footerPaddingLeft: preciseLayoutValue(reedenFooterPadding.left, 0), footerPaddingRight: preciseLayoutValue(reedenFooterPadding.right, 0),
      paddingLeft: number(physicalLayout.bodyPaddingDp.left, 24), paddingRight: number(physicalLayout.bodyPaddingDp.right, 24),
      fontFamily: null, englishFontFamily: null, titleFontFamily: null, statusBarFontFamily: null,
      lightColorSchema: null, darkColorSchema: null, useDarkMode: false,
      themeScheduleNightStartMinutes: 1320, themeScheduleNightEndMinutes: 420,
      isEnabledEyeProtectedMode: false, eyeProtectedModeIntensity: 20,
      turnPageType: options && options.md3Source ? readerTurn(options.md3Source, true) : readerTurn(config, false),
      leftToRightPageTurn: false, disableTapTurnPageAnimation: false,
      statusBarFontSize: 12,
      headerStatusBarFontSize: number(config.headerFontSize, 12), footerStatusBarFontSize: number(config.applyHeaderStyle === true ? config.headerFontSize : config.footerFontSize, 12), annotationFontSize: -1, processType: "fullPage",
      enableCssStyle: true, enableCssBackground: true, enableCssBackgroundColor: true, enableCssFont: true,
      enableCssFontWeight: true, enableCssFontStyle: true, enableCssFontSize: true, enableCssPadding: true,
      enableCssFontColor: true, enableCssTextAlignIndent: true, enableCssVisualEffect: true, naturalScrolling: true,
      textJustificationMode: "all", lineUnderlineStyle: ({ 1: "solid", 2: "dashed" })[config.underlineMode] || "none",
      lineUnderlineHeight: number(config.underlineStrokeWidth, 1), lineUnderlineFullWidth: config.underlineExtend === true,
      lineUnderlineOffset: number(config.underlinePadding, options && options.md3Source ? 10 : 12) - 10, lineUnderlineOpacity: 40, lineUnderlineDashLength: number(config.underlineDashLength, 6),
      lineUnderlineExcludeTitle: true, showBatteryPercent: true, enableDarkModeImageInvert: false,
      darkModeImageOpacity: 1, translucentLayoutPageOpacity: 1, enableFloatLayout: false,
      cssBackgroundImageScaleMode: "auto"
    };
    writeRedSlots(layout, options && options.md3Source || config, physicalLayout);
    return applyLayoutCalibration(layout, options, "reeden");
  }

  function archiveThemeToReeden(config, isNight, ids) {
    var opacity = alphaByte(config.uiLayoutAlpha == null ? 100 : config.uiLayoutAlpha);
    var result = {
      primaryColor: toArgb(config.primaryColor || config.accentColor, 255, isNight ? "#FFF5F5F5" : "#FF315F4C"),
      backgroundColor: toArgb(config.backgroundColor, 255, isNight ? "#FF000000" : "#FFF2F3F5"),
      foregroundColor: toArgb(config.uiFontColor || config.titleFontColor, 255, isNight ? "#FFFFFFFF" : "#FF171717"),
      mutedForegroundColor: toArgb(config.uiFontColor || config.titleFontColor, 180, isNight ? "#FF8C8C8E" : "#FF5E6863"),
      cardColor: toArgb(config.cardColor, opacity, isNight ? "#FF171719" : "#FFFFFFFF"),
      cardForegroundColor: toArgb(config.uiFontColor || config.titleFontColor, 255, isNight ? "#FFFFFFFF" : "#FF171717"),
      popoverColor: toArgb(config.bottomBackground || config.cardColor, 255, isNight ? "#FF181818" : "#FFFFFFFF"),
      mutedColor: toArgb(config.mutedColor, 255, isNight ? "#FF303030" : "#FFE9EAED"),
      borderColor: toArgb(config.panelBorderColor, alphaByte(config.panelBorderAlpha == null ? 100 : config.panelBorderAlpha), isNight ? "#FF242426" : "#FFD7DAE0"),
      dividerColor: toArgb(config.panelBorderColor, 180, isNight ? "#FF242426" : "#FFE2E4E8"),
      inputBackgroundColor: toArgb(config.searchFieldBackgroundColor || config.bottomBackground, 255, isNight ? "#FF202124" : "#FFFFFFFF"),
      inputBorderColor: toArgb(config.panelBorderColor, 255, isNight ? "#FF424248" : "#FFD7DAE0"),
      accentColor: toArgb(config.accentColor || config.primaryColor, 255, isNight ? "#FFF5F5F5" : "#FF315F4C"),
      searchFieldBackgroundColor: toArgb(config.searchFieldBackgroundColor, 255, isNight ? "#FF1C1C1D" : "#FFFFFFFF"),
      tabBackgroundColor: toArgb(config.tabBackgroundColor, 255, isNight ? "#FF1C1C20" : "#FFE1E3E8")
    };
    if (config.backgroundImgPath && ids.background) result.backgroundImage = ids.background;
    if (config.panelBackgroundImgPath && ids.panel) { result.cardBackgroundImage = ids.panel; result.cardBackgroundImageOpacity = number(config.uiLayoutAlpha, 100) / 100; }
    if (ids.cover) result.coverGalleryId = ids.cover;
    if (ids.navbar) result.navbarPackId = ids.navbar;
    if (ids.reader) result.readerColorSchemaId = ids.reader;
    result.themeEffectType = "ripple";
    return result;
  }

  async function findLayoutBackground(parsed, isNight) {
    if (!parsed) return null;
    var configured = isNight ? parsed.config.bgStrNight : parsed.config.bgStr;
    var requested = basename(configured || "");
    var bgType = isNight ? parsed.config.bgTypeNight : parsed.config.bgType;
    if (!requested || Number(bgType) !== 2) return null;
    var path = resolveLayoutAsset(parsed.zip, configured, parsed.configPath);
    if (!path) return null;
    var cached = parsed.backgrounds && parsed.backgrounds.get(path);
    return { path: path, bytes: cached || await fileBytes(parsed.zip, path) };
  }

  async function writeNavbar(output, component, base, warnings) {
    if (!component || !component.config || !component.config.icons) return 0;
    var count = 0;
    for (var archiveName of Object.keys(archiveToReedenNav)) {
      var reedenName = archiveToReedenNav[archiveName];
      for (var state of ["normal", "selected"]) {
        var key = archiveName === "search_single" ? "search_single" : archiveName + "_" + state;
        var path = resolveComponentPath(component, component.config.icons[key]);
        var bytes = await fileBytes(component.zip, path);
        if (!bytes) continue;
        bytes = await normalizeNavbarImage(bytes);
        output.file(joinPath(base, reedenName + "_" + state + ".png"), bytes);
        count += 1;
      }
    }
    return count;
  }

  function md3NavigationAssetKey(md3Name, state) {
    return "navigation." + md3Name + (state === "selected" ? ".selected" : "");
  }

  function md3NavigationConfigKey(md3Name, state) {
    var base = md3NavConfigKeys[md3Name];
    return base ? base + (state === "selected" ? "Selected" : "") : null;
  }

  function md3NavigationAssetPath(manifest, config, md3Name, state) {
    var manifestAssets = manifest && manifest.assets || {};
    var assetKey = md3NavigationAssetKey(md3Name, state);
    if (manifestAssets[assetKey]) return manifestAssets[assetKey];
    var configKey = md3NavigationConfigKey(md3Name, state);
    return configKey && config && config[configKey] || null;
  }

  // Reeden expects two nested color maps. Link to each real variant, then
  // duplicate only the absent slot in a one-mode package.
  function writeReaderSchemas(output, readers) {
    readers.forEach(function (item) {
      var schema = item.schema;
      ["light", "dark"].forEach(function (key) {
        var source = readers.find(function (entry) { return entry.schema.themeMode === key; });
        item.layout[key + "ColorSchema"] = source ? source.schema : Object.assign({}, schema, { id: makeReedenId(), themeMode: key });
      });
      item.layout.useDarkMode = schema.themeMode === "dark";
      var reader = {
        name: schema.name, backgroundColor: schema.backgroundColor, textColor: schema.textColor, primaryColor: schema.primaryColor,
        backgroundImageUrl: schema.backgroundImageUrl, backgroundImageOpacity: schema.backgroundImageOpacity, backgroundImageFit: schema.backgroundImageFit,
        statusBarFontColorMode: 0, headerStatusBarFontColor: schema.headerStatusBarFontColor, footerStatusBarFontColor: schema.footerStatusBarFontColor,
        layoutConfig: compactJson(item.layout), boundTitleStyle: item.title, themeMode: schema.themeMode
      };
      if (item.rules && item.rules.length) {
        reader.boundHighlightRuleIds = item.ids;
        reader.boundHighlightRules = item.rules;
      }
      output.file(joinPath(item.base, "schema.json"), compactJson(reader), item.comment ? {comment:item.comment} : {});
    });
  }

  async function convertArchiveToReeden(appearanceInput, layoutInput, options) {
    return convertArchiveViaSchemas(appearanceInput, layoutInput, options, false);
  }
  async function convertArchiveViaSchemas(appearanceInput, layoutInput, options, toReadingo) {
    var parsed = await parseAppearance(appearanceInput);
    var warnings = [];
    var layoutParsed = layoutInput ? await parseLayout(layoutInput, warnings) : null;
    return writeReaderTarget(parsed, layoutParsed, options, warnings, toReadingo);
  }
  async function writeReaderTarget(parsed, layoutParsed, options, warnings, toReadingo) {
    var output = new JSZip();
    var components = [false, true].map(function (isNight) {
      var component = componentOf(parsed, "THEME", isNight);
      return { isNight: isNight, component: component, config: component && component.config ? (component.config.config || component.config) : null };
    }).filter(function (entry) { return entry.config; });
    if (!components.length) throw new Error("Archive 应用主题包中没有 THEME 组件。");
    var primary = components[0].config;
    var name = safeName(primary.themeName || parsed.appearance.name || "Archive 转换主题");
    var theme = { name: name };
    var coverGalleryBySignature = Object.create(null);
    var readConfig = layoutParsed ? layoutParsed.config : {};
    var readers = [];
    var titleSource = options && options.md3Source;
    var split = !toReadingo && standardChapterSplit(titleSource) ? md3TitleSegments(titleSource, warnings) : null;
    if (!split && titleSource && Number(titleSource.titleMode) !== 2 && Number(titleSource.titleSegType) > 0) {
      warnings.push((toReadingo ? "Readingo" : "Reeden") + " 不能按原指定的字数或分隔符拆分章节标题，已保留整行。精确分段可选阅读模板。");
    }
    // An Archive ZIP converted from MD3 can still contain the source rules
    // and their images even though Archive's native layout ignores them.
    var highlights = !toReadingo && options && options.reedenHighlights;
    if (!highlights && !(options && options.includeHighlights === false) && Array.isArray(readConfig.highlightRules)) {
      if (!toReadingo) highlights = await convertMd3HighlightRulesToReeden(layoutParsed, warnings);
      else if (readConfig.highlightRules.some(function (r) { return r && r.enabled !== false; })) {
        warnings.push("Readingo 可保留高亮颜色，无法使用原排版的正则高亮和装饰框。");
      }
    }

    for (var entry of components) {
      var isNight = entry.isNight;
      var key = modeKey(isNight);
      var config = entry.config;
      var component = entry.component;
      var ids = { background: null, panel: null, cover: makeReedenId(), navbar: makeReedenId(), reader: makeReedenId() };
      var background = await fileBytes(component.zip, resolveComponentPath(component, config.backgroundImgPath));
      var panel = await fileBytes(component.zip, resolveComponentPath(component, config.panelBackgroundImgPath));
      if (background) { output.file(key + "/theme_bg.img", background); ids.background = md5Hex(background); }
      if (panel) { output.file(key + "/card_bg.img", panel); ids.panel = md5Hex(panel); }

      var navbarComponent = componentOf(parsed, "NAVIGATION_BAR", isNight);
      var navbarBase = "navbar_pack/" + ids.navbar;
      var navbarCount = await writeNavbar(output, navbarComponent, navbarBase, warnings);
      if (navbarCount) output.file(joinPath(navbarBase, "meta.json"), compactJson({
        name: name, matchMode: "byType", isNight: isNight,
        archiveNavigation: navigationStyle(navbarComponent && navbarComponent.config)
      }));
      else ids.navbar = null;

      var coverComponent = componentOf(parsed, "COVER_COLLECTION", isNight);
      var coverConfig = coverComponent && coverComponent.config;
      if (coverComponent && coverConfig) {
        var coverBase = "cover_gallery/" + ids.cover;
        var coverCount = 0;
        var coverPaths = componentImagePaths(coverComponent, coverConfig);
        var coverBytesList = [];
        for (var index = 0; index < coverPaths.length; index += 1) {
          var sourcePath = coverPaths[index];
          var coverBytes = await fileBytes(coverComponent.zip, sourcePath);
          if (!coverBytes) continue;
          coverBytesList.push(coverBytes);
          coverCount += 1;
        }
        if (coverCount) {
          var coverSignature = coverBytesList.map(function (bytes) { return md5Hex(bytes); }).join(":");
          if (coverGalleryBySignature[coverSignature]) {
            ids.cover = coverGalleryBySignature[coverSignature];
          } else {
            coverGalleryBySignature[coverSignature] = ids.cover;
            // Keep metadata before image entries, matching Reeden's exported
            // RED packages and its sequential gallery importer.
            output.file(joinPath(coverBase, "meta.json"), compactJson({ name: coverConfig.name || name, transparentOptimization: false }));
            for (var coverIndex = 0; coverIndex < coverBytesList.length; coverIndex += 1) {
              // Reeden expects numbered .jpg entries even when embedded bytes
              // are PNG (as in exported samples).
              output.file(joinPath(coverBase, (coverIndex + 1) + ".jpg"), coverBytesList[coverIndex], { compression: "STORE" });
            }
          }
        } else { ids.cover = null; warnings.push("Archive " + modeLabel(isNight) + "封面组件未找到可读取的图片，已跳过封面图集。"); }
      } else if (componentOf(parsed, "COVER_COLLECTION", isNight)) {
        ids.cover = null; warnings.push("Archive " + modeLabel(isNight) + "封面组件配置无效，已跳过封面图集。");
      } else ids.cover = null;

      var layoutBackground = await findLayoutBackground(layoutParsed, isNight);
      var readerBase = "reader_schema/" + ids.reader;
      if (layoutBackground) output.file(joinPath(readerBase, "bg.img"), layoutBackground.bytes);
      var layout = defaultReedenLayout(readConfig, Boolean(layoutBackground), options);
      var readerBackgroundAssetId = layoutBackground ? md5Hex(layoutBackground.bytes) : null;
      var timestamp = Date.now();
      var configuredBg = isNight ? readConfig.bgStrNight : readConfig.bgStr;
      var configuredText = isNight ? readConfig.textColorNight : readConfig.textColor;
      var configuredAccent = isNight ? readConfig.textAccentColorNight : readConfig.textAccentColor;
      var fallbackBackground = isNight ? "#FF000000" : "#FFF2F3F5";
      var fallbackText = isNight ? "#FFFFFFFF" : "#FF303030";
      var fallbackAccent = isNight ? "#FFFE4D55" : "#FF315F4C";
      var md3Tips = options && options.md3Source;
      var readerText = readerArgb(configuredText || config.uiFontColor || config.titleFontColor, fallbackText);
      var tipFallback = md3Tips ? readerText : readerArgb(configuredAccent, fallbackAccent);
      var headerColor = readerTipColor(md3Tips || readConfig, "Header", isNight, tipFallback, md3Tips);
      var footerColor = readerTipColor(md3Tips || readConfig, "Footer", isNight, tipFallback, md3Tips);
      var reedenHlMode = highlights && ((isNight && highlights.dark) || highlights.light);
      var boundRuleIds = reedenHlMode && Array.isArray(reedenHlMode.ids) && reedenHlMode.ids.length ? reedenHlMode.ids.slice() : null;
      var colorSchema = {
        id: makeReedenId(), updateAt: timestamp, createAt: timestamp, name: readConfig.name || name + (isNight ? " Night" : ""),
        encrypted: null, hidden: false, builtin: false,
        backgroundColor: toArgb(typeof configuredBg === "string" && configuredBg.charAt(0) === "#" ? configuredBg : config.backgroundColor, 255, fallbackBackground),
        backgroundImageUrl: readerBackgroundAssetId, backgroundImageOpacity: number(isNight ? readConfig.bgAlphaNight ?? readConfig.bgAlpha : readConfig.bgAlpha, 100) / 100,
        textColor: readerText,
        primaryColor: readerArgb(configuredAccent || config.primaryColor || config.accentColor, fallbackAccent),
        layoutConfig: null, boundHighlightRuleIds: boundRuleIds ? compactJson(boundRuleIds) : null, statusBarFontColorMode: 0, statusBarFontColor: null,
        headerStatusBarFontColor: headerColor, footerStatusBarFontColor: footerColor, popupBackgroundColor: null,
        backgroundImageFit: layoutBackground ? "fill" : null, backgroundImageBlur: 0, sortOrder: -1, groupId: null, themeMode: key
      };
      if (layout.lineUnderlineStyle !== "none" || md3Tips) {
        var ruleColor = isNight ? readConfig.underlineColorNight : readConfig.underlineColor;
        if (ruleColor != null && ruleColor !== "") {
          var underlineInk = readerArgb(ruleColor, colorSchema.textColor);
          layout.lineUnderlineOpacity = alphaPercent(underlineInk, 100);
          layout.lineUnderlineColor = "#FF" + underlineInk.slice(3);
        }
      }
      var binding = bindReaderTitle(layout, isNight ? readConfig.titleColorNight : readConfig.titleColor,
        colorSchema.textColor, colorSchema.name, Number(readConfig.titleMode) === 2, split,
        !!(md3Tips && md3Tips[isNight ? "titleColorNight" : "titleColor"]));
      readers.push({
        schema: colorSchema, base: readerBase, layout: layout, title: binding, ids: boundRuleIds,
        rules: reedenHlMode && reedenHlMode.entries,
        comment: redLayoutNote(layout, options, isNight)
      });
      var reedenTheme = archiveThemeToReeden(config, isNight, ids);
      if (!background) delete reedenTheme.backgroundImage;
      if (!panel) delete reedenTheme.cardBackgroundImage;
      theme[key] = reedenTheme;
    }
    writeReaderSchemas(output, readers);
    if (highlights && highlights.sheet && highlights.sheet.styles.length) {
      if (highlights.sheet.styles.some(function (s) { return s.original; })) {
        var byMode = function (mode) { return readers.find(function (e) { return e.schema.themeMode === mode; }); };
        highlights.sheet.layoutKey = markLayoutKey(theme,byMode("light"),byMode("dark"));
      }
      output.file(ruleSheetPath,compactJson(highlights.sheet));
    }
    if (!toReadingo && !theme.light) theme.light = {
      primaryColor: "#FF315F4C", backgroundColor: "#FFF2F3F5", foregroundColor: "#FF171717",
      mutedForegroundColor: "#FF5E6863", cardColor: "#FFFFFFFF", cardForegroundColor: "#FF171717",
      popoverColor: "#FFFFFFFF", mutedColor: "#FFE9EAED", borderColor: "#FFD7DAE0",
      dividerColor: "#FFE2E4E8", inputBackgroundColor: "#FFFFFFFF", inputBorderColor: "#FFD7DAE0",
      accentColor: "#FF315F4C", searchFieldBackgroundColor: "#FFFFFFFF", tabBackgroundColor: "#FFE1E3E8", author: name
    };
    if (!toReadingo && !theme.dark) theme.dark = {
      primaryColor: "#FFF5F5F5", backgroundColor: "#FF000000", foregroundColor: "#FFFFFFFF",
      mutedForegroundColor: "#FF8C8C8E", cardColor: "#FF171719", cardForegroundColor: "#FFFFFFFF",
      popoverColor: "#FF181818", mutedColor: "#FF303030", borderColor: "#FF242426",
      dividerColor: "#FF242426", inputBackgroundColor: "#FF202124", inputBorderColor: "#FF424248",
      accentColor: "#FFF5F5F5", cardBorder: false, searchFieldBackgroundColor: "#FF1C1C1D",
      tabBackgroundColor: "#FF1C1C20", author: name
    };
    if (!layoutParsed) warnings.push("未提供 Archive 排版 ZIP，已生成默认阅读排版。");
    if (layoutParsed && (readConfig.textFont || findFilePath(layoutParsed.zip, function (path) { return /\.(ttf|otf|woff2?|ttc)$/i.test(path); }))) warnings.push((titleSource ? "MD3" : "Archive") + (toReadingo ? " 排版字体未内嵌，请在 Readingo 中选择本地字体。" : " 排版字体无法可靠映射为 Reeden 字体资源 ID，将使用 Reeden 默认字体。"));
    for (var sourceEntry of components) {
      var sourceConfig = sourceEntry.config;
      if (sourceConfig.uiFontPath || sourceConfig.titleFontPath) warnings.push("Archive 的界面和标题字体无法嵌入 " + (toReadingo ? "Readingo" : "Reeden") + " 主题。");
    }
    if (componentOf(parsed, "TOP_BAR", false) || componentOf(parsed, "TOP_BAR", true)) warnings.push("Archive 顶部栏在 " + (toReadingo ? "Readingo" : "Reeden") + " 中没有对应项，未写入。");
    if (toReadingo) return writeReadingo({ zip: output, theme: theme }, warnings, options && options.nativeSpacing && options.md3Source);
    return writeReeden(output, theme, warnings);
  }
  async function writeReeden(output, theme, warnings) {
    var name = safeName(theme.name);
    output.file("theme.json", compactJson(theme));
    moveZipEntryFirst(output, "theme.json");
    var zipBytes = await generateThemeZip(output);
    var redBytes = new Uint8Array(RED_HEADER.length + zipBytes.length);
    redBytes.set(RED_HEADER, 0); redBytes.set(zipBytes, RED_HEADER.length);
    return { name: name, warnings: Array.from(new Set(warnings)), files: [{ name: name + ".red", bytes: redBytes, mime: "application/octet-stream", role: "Reeden 主题" }] };
  }

  function defaultMd3Config(day, night, selectedAlbumId) {
    day = day || {}; night = night || {};
    return {
      appColumnBackgroundOpacity: 100, appTheme: "12", baseCardBorderColor: 0, baseCardBorderColorNight: 0,
      baseCardBorderWidth: 1, baseCardCornerRadius: 16, bgImageBlurring: 0, bgImageNBlurring: 0,
      bookInfoBackgroundBlur: "on", bookInfoDefaultCoverBackground: "on", bookInfoFollowCoverColor: true,
      bookInfoInputColor: 0, bookInfoNetworkCoverBackground: "on",
      bookshelfCardColor: colorToSignedInt(day.cardColor, "#FFFFFFFF"), bookshelfCardColorDark: colorToSignedInt(night.cardColor, "#FF171719"),
      bottomBarBlurAlpha: 40, bottomBarBlurRadius: 10, bottomBarLensRadius: 24, bottomBarOpacity: 94,
      cNPrimary: colorToSignedInt(night.primaryColor || night.accentColor, "#FFF5F5F5"),
      cPrimary: colorToSignedInt(day.primaryColor || day.accentColor, "#FF315F4C"),
      composeEngine: "material", containerOpacity: number(day.uiLayoutAlpha, 74), coverDefaultColor: true,
      coverDefaultImage: "", coverDefaultImageDark: "", coverInfoOrientation: "0", coverLoadOnlyWifi: false,
      coverShadowColor: -16777216, coverShadowColorN: -1, coverShowAuthor: true, coverShowAuthorN: true,
      coverShowName: false, coverShowNameN: false, coverShowShadow: false, coverShowStroke: true,
      coverTextColor: colorToSignedInt(day.uiFontColor, "#FF000000"), coverTextColorN: colorToSignedInt(night.uiFontColor, "#FFFFFFFF"),
      coverUseDefault: true, customContrast: "Default", customMode: "tonalSpot", customTagColorsJson: "[]",
      defaultHomePage: "bookshelf", disableSplicedColumnGroupCornerRadius: true, enableBlur: true,
      enableContainerBackgroundImage: Boolean(day.backgroundImgPath || night.backgroundImgPath), enableCustomTagColors: false,
      enableDeepPersonalization: false, enableItemDivider: false, enableProgressiveBlur: true,
      fontScale: number(day.fontScale, 0), glassCardBackgroundOpacity: number(day.uiLayoutAlpha, 74),
      isPredictiveBackEnabled: true, isPureBlack: false, itemDividerColor: 0, itemDividerLength: 80,
      itemDividerWidth: 1, labelContainerColor: 0, labelContainerColorNight: 0, labelVisibilityMode: "auto",
      launcherIcon: "launcherw", mainNavigationOrder: "home,bookshelf,explore,rss,my", materialVersion: "material3",
      navIconBookshelf: "", navIconBookshelfSelected: "", navIconExplore: "", navIconExploreSelected: "", navIconHome: "", navIconHomeSelected: "", navIconMy: "", navIconMySelected: "", navIconRss: "", navIconRssSelected: "",
      overrideBaseCardBorder: false, overrideBaseCardCornerRadius: true, paletteStyle: "tonalSpot",
      primaryTextColor: colorToSignedInt(day.uiFontColor, "#FF000000"), primaryTextColorNight: colorToSignedInt(night.uiFontColor, "#FFFFFFFF"),
      secondaryTextColor: 0, secondaryTextColorNight: 0, secondaryThemeColor: 0, secondaryThemeColorNight: 0,
      selectedCoverAlbumId: selectedAlbumId || "", showBottomView: true, showDiscovery: true, showHome: true,
      showRss: true, showStatusBar: true, swipeAnimation: true, tabletInterface: "auto",
      themeBackgroundColor: colorToSignedInt(day.backgroundColor, "#FFF2F3F5"),
      themeBackgroundColorNight: colorToSignedInt(night.backgroundColor, "#FF000000"),
      themeColor: colorToSignedInt(day.primaryColor, "#FF315F4C"), themeColorNight: colorToSignedInt(night.primaryColor, "#FFF5F5F5"),
      themeMode: day && Object.keys(day).length ? (night && Object.keys(night).length ? "0" : "1") : "2", topBarBlurAlpha: 73, topBarBlurRadius: 29, topBarOpacity: 100,
      useFlexibleTopAppBar: false, useFloatingBottomBar: true, useFloatingBottomBarLiquidGlass: true, useMiuixMonet: false
    };
  }

  function augmentMd3ReadConfig(config) {
    var result = Object.assign({}, config || {});
    var defaults = {
      applyHeaderStyle: true, customTipFooterLeft: "", customTipFooterMiddle: "", customTipFooterRight: "",
      customTipHeaderLeft: "", customTipHeaderMiddle: "", customTipHeaderRight: "",
      dottedBase: 6, dottedLine: true, dottedRatio: 6, footerFont: "", footerFontSize: 12,
      headerFont: "", headerFontSize: 12, highlightRules: [], shadowColor: result.textColor || "#000000",
      shadowColorN: result.textColorNight || "#ADADAD", shadowDx: 1, shadowDy: 1, shadowRadius: 0,
      textItalic: false, textShadow: false, tipFooterColor: 0, tipFooterColorNight: 0,
      tipHeaderColor: 0, tipHeaderColorNight: 0, titleBold: 500, titleColor: 0, titleColorNight: 0, titleSize: 20,
      titleFont: "", titleLineSpacingExtra: 12, titleLineSpacingSub: 12, titleSegDistance: 4,
      titleSegFlag: "", titleSegScaling: 1, titleSegType: 0, underline: false,
      underlineColor: result.textColor || "#000000", underlineColorNight: result.textColorNight || "#ADADAD",
      underlineExtend: false, underlineHeight: 1, underlinePadding: 10
    };
    Object.keys(defaults).forEach(function (key) { if (result[key] == null) result[key] = defaults[key]; });
    if (result.bgType === 2 && result.bgStr) result.bgStr = basename(result.bgStr);
    if (result.bgTypeNight === 2 && result.bgStrNight) result.bgStrNight = basename(result.bgStrNight);
    return result;
  }

  // Native readers load background images by basename. Flatten only the
  // referenced files and allocate independent names on a collision.
  function warnMissingLayoutAsset(warnings, font) {
    var note = font ? "排版引用的部分字体未打包、文件不完整或重名，相关文字将使用默认字体。" :
      "部分高亮背景未打包或无法确定对应图片，已保留文字样式。";
    if (warnings && !warnings.includes(note)) warnings.push(note);
  }

  async function copyLayoutAssets(parsed, output, config, warnings) {
    var byPath = new Map(), occupied = new Set();
    for (var key of Object.keys(parsed.zip.files)) {
      occupied.add(key.split("/")[0].toLowerCase());
    }
    // Native importers resolve fonts and backgrounds from the directory
    // containing readConfig.json. Rebind all consumers of the same file once.
    function bind(obj, key, kind) {
      if (!obj || !obj[key]) return;
      var path = resolveLayoutAsset(parsed.zip, obj[key], parsed.configPath);
      if (!path || basename(path).toLowerCase() === "readconfig.json") {
        if (kind !== "bg") {
          warnMissingLayoutAsset(warnings, kind === "font");
          obj[key] = "";
        }
        return;
      }
      if (!byPath.has(path)) {
        var name = basename(path), index = 0;
        if (path !== name) {
          while (occupied.has(name.toLowerCase())) name = kind + "_" + (++index) + "_" + basename(path);
        }
        occupied.add(name.toLowerCase());
        byPath.set(path, name);
      }
      obj[key] = byPath.get(path);
    }
    for (var suffix of ["", "Night", "EInk"]) {
      if (Number(config["bgType"+suffix]) === 2) bind(config, "bgStr"+suffix, "bg");
    }
    for (var font of ["textFont","titleFont","headerFont","footerFont"]) bind(config, font, "font");
    for (var rule of (Array.isArray(config.highlightRules) ? config.highlightRules : [])) {
      bind(rule, "fontPath", "font");
      bind(rule, "bgImage", "highlight");
      bind(rule, "bgImageNight", "highlight");
      bind(rule, "nightBgImage", "highlight");
    }
    for (var entry of Object.keys(parsed.zip.files)) {
      if (parsed.zip.files[entry].dir || basename(entry).toLowerCase() === "readconfig.json") continue;
      var bytes = parsed.backgrounds.get(entry) || await parsed.zip.file(entry).async("uint8array");
      output.file(byPath.get(entry) || entry, bytes);
    }
  }

  // A ZIP entry comment preserves the safe-area choice without adding MD3 fields.
  function md3TopNote(config) {
    return "orange:system-top:" + config.headerPaddingTop;
  }
  function hasMd3SystemTop(parsed) {
    var entry = parsed && parsed.zip.file("readConfig.json");
    return entry && entry.comment === md3TopNote(parsed.config) && parsed.config.headerMode === 1;
  }
  async function buildMd3Layout(layoutInput, fallbackName, extraHighlights, options, warnings) {
    var output = new JSZip();
    var config = { name: fallbackName || "转换排版", bgStr: "#FFFFFF", bgType: 0, bgAlpha: 100, textColor: "#303030", textColorNight: "#ADADAD", textAccentColor: "#315F4C", textAccentColorNight: "#FE4D55", textSize: 17 };
    if (layoutInput) {
      var parsed = await parseLayout(layoutInput, warnings);
      config = archiveReadConfigToMd3(parsed.config, options && options.md3Bridge);
      await copyLayoutAssets(parsed, output, config, warnings);
    }
    config = augmentMd3ReadConfig(config);
    normalizeReaderSpacing(config, options, "md3");
    if (options && options.includeHighlights === false) config.highlightRules = [];
    else if (extraHighlights && Array.isArray(extraHighlights.rules) && extraHighlights.rules.length) {
      var layoutName = safeName(config.name || fallbackName || "转换排版");
      var configNameJson = jsonText([layoutName]);
      config.highlightRules = extraHighlights.rules.map(function (rule, idx) {
        var copy = Object.assign({}, rule);
        copy.configName = configNameJson;
        if (copy.position == null) copy.position = idx;
        return copy;
      });
      reserveFrameInsets(config, extraHighlights.titleMeta || [], warnings);
      var imageHashes = new Map();
      (extraHighlights.images || []).forEach(function (img) {
        if (img && img.filename && img.bytes) {
          output.file(img.filename, img.bytes);
          imageHashes.set(img.filename, md5Hex(img.bytes).toLowerCase());
        }
      });
      await storeSourceMarks(output, config.highlightRules.map(function (rule, i) {
        var meta = (extraHighlights.titleMeta || [])[i] || {};
        return {rule:rule, source:meta.source, canEnable:meta.canEnable, imageHash:imageHashes.get(rule.bgImage)};
      }), null, warnings);
    }
    output.file("readConfig.json", jsonText(config), hasMd3SystemTop(parsed) ? {comment:md3TopNote(config)} : {});
    return { name: safeName(config.name || fallbackName || "转换排版"), bytes: await generateThemeZip(output) };
  }

  function archiveConfigFromMd3(parsed, fallbackName, options) {
    var config = parsed ? Object.assign({}, parsed.config) : { name: fallbackName || "MD3 排版", bgStr: "#FFFFFF", bgType: 0, bgAlpha: 100 };
    if (parsed) {
      config = md3ReadConfigToArchive(config);
      if (options && options.includeHighlights === false) config.highlightRules = [];
      ["Header", "Footer"].forEach(function (prefix) {
        slotNames.forEach(function (side) {
          var slot = nativeSlot(parsed.config, prefix, side);
          var key = prefix + (side === "Center" ? "Middle" : side);
          config["tip"+key] = slot.type === "custom" ? fallbackField(slot.text) : statusToArchive(slot.type);
        });
      });
    }
    normalizeReaderSpacing(config, options, "archive");
    return config;
  }
  async function buildArchiveLayoutFromMd3(parsed, fallbackName, options, warnings) {
    var output = new JSZip();
    var config = archiveConfigFromMd3(parsed, fallbackName, options);
    if (parsed) await copyLayoutAssets(parsed, output, config, warnings);
    if (Number(config.bgType) === 2 && config.bgStr) config.bgStr = ARCHIVE_BG_ROOT + basename(config.bgStr);
    if (Number(config.bgTypeNight) === 2 && config.bgStrNight) config.bgStrNight = ARCHIVE_BG_ROOT + basename(config.bgStrNight);
    output.file("readConfig.json", jsonText(config), hasMd3SystemTop(parsed) ? {comment:md3TopNote(config)} : {});
    return { name: safeName(config.name || fallbackName || "MD3 排版"), bytes: await generateThemeZip(output) };
  }

  async function convertArchiveToMd3(appearanceInput, layoutInput, options) {
    return writeMd3(await parseAppearance(appearanceInput), layoutInput, options);
  }
  async function writeMd3(parsed, layoutInput, options) {
    var dayComponent = componentOf(parsed, "THEME", false);
    var nightComponent = componentOf(parsed, "THEME", true);
    if ((!dayComponent || !dayComponent.config) && (!nightComponent || !nightComponent.config)) throw new Error("Archive 应用主题包中没有 THEME 组件。");
    var day = dayComponent && (dayComponent.config.config || dayComponent.config);
    var night = nightComponent && (nightComponent.config.config || nightComponent.config);
    var primary = day || night;
    var name = safeName(primary.themeName || parsed.appearance.name || "Archive 转换主题");
    var output = new JSZip();
    var assets = {};
    var warnings = [];
    var generatedSelectedNavigation = [];

    for (var entry of [{ isNight: false, component: dayComponent, config: day }, { isNight: true, component: nightComponent, config: night }]) {
      if (!entry.component || !entry.config) continue;
      var backgroundPath = resolveComponentPath(entry.component, entry.config.backgroundImgPath);
      var background = await fileBytes(entry.component.zip, backgroundPath);
      if (background) {
        var backgroundTarget = "assets/background/" + (entry.isNight ? "dark" : "light") + "." + detectImageExtension(background, backgroundPath);
        output.file(backgroundTarget, background);
        assets["background." + (entry.isNight ? "dark" : "light")] = backgroundTarget;
      }
    }
    var fontComponent = dayComponent || nightComponent;
    var fontConfig = day || night;
    var fontPath = resolveComponentPath(fontComponent, fontConfig.uiFontPath || fontConfig.titleFontPath);
    var font = await fileBytes(fontComponent.zip, fontPath);
    if (font) { output.file("assets/fonts/app.ttf", font); assets["font.app"] = "assets/fonts/app.ttf"; }

    var dayNavbar = componentOf(parsed, "NAVIGATION_BAR", false);
    var nightNavbar = componentOf(parsed, "NAVIGATION_BAR", true);
    var navbar = dayNavbar || nightNavbar;
    var fallbackNavbar = navbar === dayNavbar ? nightNavbar : dayNavbar;
    var selectedAccent = (primary && (primary.primaryColor || primary.accentColor)) || "#315F4C";
    async function readArchiveNavbarIcon(archiveName, state) {
      var componentsToTry = [navbar, fallbackNavbar].filter(function (item) { return item && item.config && item.config.icons; });
      for (var comp of componentsToTry) {
        var iconSource = comp.config.icons[archiveName + "_" + state];
        var iconPath = resolveComponentPath(comp, iconSource);
        var iconBytes = await fileBytes(comp.zip, iconPath);
        if (iconBytes) return { bytes: iconBytes, path: iconPath };
      }
      return null;
    }
    if ((navbar && navbar.config && navbar.config.icons) || (fallbackNavbar && fallbackNavbar.config && fallbackNavbar.config.icons)) {
      for (var archiveName of Object.keys(archiveToMd3Nav)) {
        var md3Name = archiveToMd3Nav[archiveName];
        for (var state of ["normal", "selected"]) {
          var foundNav = await readArchiveNavbarIcon(archiveName, state);
          var icon = foundNav ? foundNav.bytes : null;
          var iconPath = foundNav ? foundNav.path : null;
          if (!icon && state === "selected") {
            var foundNormal = await readArchiveNavbarIcon(archiveName, "normal");
            if (foundNormal) {
              var generatedIcon = await generateSelectedNavbarImage(foundNormal.bytes, selectedAccent);
              if (generatedIcon) {
                icon = generatedIcon;
                iconPath = md3Name + "-selected.png";
              } else {
                icon = foundNormal.bytes;
                iconPath = foundNormal.path;
              }
              generatedSelectedNavigation.push(md3Name);
            }
          }
          if (!icon) continue;
          var navExt = detectImageExtension(icon, iconPath);
          if (navExt === "img") navExt = "png";
          var iconTarget = "assets/navigation/" + md3Name + (state === "selected" ? "-selected" : "") + "." + navExt;
          output.file(iconTarget, icon);
          assets[md3NavigationAssetKey(md3Name, state)] = iconTarget;
        }
      }
    }

    var coverAlbums = [];
    var coverSelection = null;
    var album = { darkImages: [], lightImages: [], name: name, ref: "album_0" };
    for (var coverEntry of [{ isNight: false, component: componentOf(parsed, "COVER_COLLECTION", false) }, { isNight: true, component: componentOf(parsed, "COVER_COLLECTION", true) }]) {
      var cover = coverEntry.component;
      if (!cover || !cover.config || !Array.isArray(cover.config.images)) continue;
      album.name = cover.config.name || album.name;
      var imageList = coverEntry.isNight ? album.darkImages : album.lightImages;
      var folderName = coverEntry.isNight ? "dark" : "light";
      for (var coverIndex = 0; coverIndex < cover.config.images.length; coverIndex += 1) {
        var coverPath = resolveComponentPath(cover, cover.config.images[coverIndex]);
        var coverBytes = await fileBytes(cover.zip, coverPath);
        if (!coverBytes) continue;
        var coverTarget = "cover-albums/album_0/" + folderName + "/image_" + coverIndex + "." + detectImageExtension(coverBytes, coverPath);
        output.file(coverTarget, coverBytes); imageList.push({ path: coverTarget });
      }
    }
    if (album.lightImages.length || album.darkImages.length) { coverAlbums.push(album); coverSelection = { albumRef: "album_0" }; }

    var config = defaultMd3Config(day, night, coverSelection ? coverSelection.albumRef : "");
    config.themeMode = day ? (night ? "0" : "1") : "2";
    if (navbar && navbar.config) {
      var navStyle = navigationStyle(navbar.config);
      config.bottomBarOpacity = navStyle.opacity;
      config.useFloatingBottomBar = navStyle.layoutMode === "floating";
      config.useFloatingBottomBarLiquidGlass = navStyle.effectMode === "glass";
      if (navStyle.layoutMode === "sidebar") warnings.push("MD3 没有相同的侧栏布局，已改为标准底栏。");
      if (dayNavbar && nightNavbar && dayNavbar !== nightNavbar) warnings.push("MD3 共用一套底栏图标和外观，优先采用日间资源，缺少时使用夜间图标。");
    }
    if (generatedSelectedNavigation.length) {
      warnings.push("源导航栏缺少独立选中态，已为 " + Array.from(new Set(generatedSelectedNavigation)).join("、") + " 生成带主题色的 MD3 选中图标；若源包提供选中资源则优先原样保留。");
    }
    output.file("manifest.json", jsonText({
      assets: assets, config: config, coverAlbums: coverAlbums, coverSelection: coverSelection,
      formatVersion: 1, modePresence: { light: Boolean(day), dark: Boolean(night) }, name: name
    }));
    var themeBytes = await generateThemeZip(output);
    var layout = await buildMd3Layout(layoutInput, name, options && options.md3Highlights, options, warnings);
    if (componentOf(parsed, "TOP_BAR", false) || componentOf(parsed, "TOP_BAR", true)) warnings.push("Archive 顶部栏在 MD3 中没有独立对应组件，未写入。");
    if (fontConfig.titleFontPath && fontConfig.uiFontPath && fontConfig.titleFontPath !== fontConfig.uiFontPath) warnings.push("MD3 只有一个应用字体槽位，已优先保留 Archive UI 字体。");
    return {
      name: name, warnings: warnings,
      files: [
        { name: name + " MD3 应用主题.zip", bytes: themeBytes, mime: "application/zip", role: "MD3 应用主题" },
        { name: layout.name + " MD3 排版.zip", bytes: layout.bytes, mime: "application/zip", role: "MD3 阅读排版" }
      ]
    };
  }

  async function buildMd3Appearance(themeInput, readerTarget) {
    var parsed = await parseMd3Theme(themeInput);
    var manifest = parsed.manifest;
    var md3Config = manifest.config || {};
    var selectedRef = manifest.coverSelection && manifest.coverSelection.albumRef;
    var albums = manifest.coverAlbums || [];
    var selectedAlbum = albums.find(function (item) { return item.ref === selectedRef; }) || albums[0];
    var name = safeName(manifest.name || selectedAlbum && selectedAlbum.name || "MD3 应用主题");
    var output = new JSZip();
    var components = [];
    var binding = { floatingBottomBarHideSearch: true, preset: "regular" };
    var warnings = [];
    var direct = [];
    // Other readers consume the same descriptors in memory. Only an actual Archive
    // export needs the nested ZIPs, UI font and enclosing appearance package.
    async function addComponent(descriptor, zip) {
      components.push(descriptor);
      if (readerTarget) direct.push(await readAppearanceComponent(descriptor, zip));
      else output.file(descriptor.path, await generateThemeZip(zip));
    }
    var presence = manifest.modePresence || {};
    var themeMode = String(md3Config.themeMode == null ? "0" : md3Config.themeMode);
    var hasLight = Object.prototype.hasOwnProperty.call(presence, "light") ? Boolean(presence.light) : themeMode !== "2";
    var hasDark = Object.prototype.hasOwnProperty.call(presence, "dark") ? Boolean(presence.dark) : themeMode !== "1";
    if (!hasLight && !hasDark) throw new Error("MD3 manifest 没有启用日间或夜间主题。");
    var md3FontPath = manifest.assets && manifest.assets["font.app"];
    var md3Font = readerTarget ? null : await fileBytes(parsed.zip, md3FontPath);
    if (readerTarget && md3FontPath) warnings.push(readerTarget === "Readingo" ? "Readingo 不支持内嵌 MD3 应用字体。" : "Reeden 主题不支持内嵌 MD3 应用字体，可选择单独导出字体。");

    for (var modeEntry of [{ isNight: false, present: hasLight }, { isNight: true, present: hasDark }]) {
      if (!modeEntry.present) continue;
      var isNight = modeEntry.isNight;
      var suffix = isNight ? "night" : "day";
      var themeZip = new JSZip();
      var themeFolder = themeZip.folder(name);
      var archiveTheme = {
        accentColor: signedColorToHex(isNight ? (md3Config.cNPrimary || md3Config.themeColorNight) : (md3Config.cPrimary || md3Config.themeColor), isNight ? "#F5F5F5" : "#315F4C"),
        backgroundColor: signedColorToHex(isNight ? md3Config.themeBackgroundColorNight : md3Config.themeBackgroundColor, isNight ? "#000000" : "#F2F3F5"),
        backgroundImgBlur: number(isNight ? md3Config.bgImageNBlurring : md3Config.bgImageBlurring, 0),
        bottomBackground: signedColorToHex(isNight ? md3Config.bookshelfCardColorDark : md3Config.bookshelfCardColor, isNight ? "#171719" : "#FFFFFF"),
        cardColor: signedColorToHex(isNight ? md3Config.bookshelfCardColorDark : md3Config.bookshelfCardColor, isNight ? "#171719" : "#FFFFFF"),
        dialogAlpha: 100, fontScale: number(md3Config.fontScale, 0), isNightTheme: isNight,
        mutedColor: isNight ? "#303030" : "#E9EAED", panelBackgroundScaleType: "crop", panelBorderAlpha: 100,
        panelBorderColor: isNight ? "#242426" : "#D7DAE0",
        primaryColor: signedColorToHex(isNight ? (md3Config.cNPrimary || md3Config.themeColorNight) : (md3Config.cPrimary || md3Config.themeColor), isNight ? "#F5F5F5" : "#315F4C"),
        searchFieldBackgroundColor: isNight ? "#1C1C1D" : "#FFFFFF", tabBackgroundColor: isNight ? "#1C1C20" : "#E1E3E8", themeName: name,
        titleFontColor: signedColorToHex(isNight ? md3Config.primaryTextColorNight : md3Config.primaryTextColor, isNight ? "#FFFFFF" : "#000000"),
        transparentNavBar: true, uiCornerReplyFollow: true, uiCornerScale: 1, uiCornerSearchFollow: true,
        uiFontColor: signedColorToHex(isNight ? md3Config.primaryTextColorNight : md3Config.primaryTextColor, isNight ? "#FFFFFF" : "#000000"),
        uiLayoutAlpha: number(md3Config.containerOpacity, 74)
      };
      var backgroundKey = "background." + (isNight ? "dark" : "light");
      var md3BackgroundPath = manifest.assets && (manifest.assets[backgroundKey] || (isNight && manifest.assets["background.night"]));
      var md3Background = await fileBytes(parsed.zip, md3BackgroundPath);
      if (md3Background) {
        var archiveBackgroundName = "background." + detectImageExtension(md3Background, md3BackgroundPath);
        themeFolder.file(archiveBackgroundName, md3Background); archiveTheme.backgroundImgPath = archiveBackgroundName;
      }
      if (md3Font) { themeFolder.file("app.ttf", md3Font); archiveTheme.uiFontPath = "app.ttf"; archiveTheme.titleFontPath = "app.ttf"; }
      themeFolder.file("theme.json", jsonText({ config: archiveTheme, dirName: name, isNightTheme: isNight, name: name, updatedAt: Date.now() }));
      await addComponent({ isNight: isNight, path: "theme_" + suffix + ".zip", type: "THEME" }, themeZip);
      binding[(isNight ? "night" : "day") + "Theme"] = { dirName: name, name: name };
    }

    var md3ToArchive = { home: "bookshelf", bookshelf: "discovery", explore: "readRecord", rss: "rss", my: "my" };
    var navAssets = {};
    for (var md3Name of Object.keys(md3ToArchive)) {
      for (var state of ["normal", "selected"]) {
        var assetPath = md3NavigationAssetPath(manifest, md3Config, md3Name, state);
        var navBytes = await fileBytes(parsed.zip, assetPath);
        if (navBytes) {
          if (!navAssets[md3Name]) navAssets[md3Name] = {};
          navAssets[md3Name][state] = navBytes;
        }
      }
    }
    if (Object.keys(navAssets).length || md3Config.bottomBarOpacity != null || md3Config.useFloatingBottomBar != null) {
      for (var navMode of [{ isNight: false, present: hasLight }, { isNight: true, present: hasDark }]) {
        if (!navMode.present) continue;
        var navZip = new JSZip();
        var navFolder = navZip.folder(name);
        var navIcons = {};
        for (var navName of Object.keys(navAssets)) {
          var archiveName = md3ToArchive[navName];
          for (var state of ["normal", "selected"]) {
            var navBytes = navAssets[navName][state];
            if (!navBytes) continue;
            var navTarget = archiveName + "_" + state + ".png";
            navFolder.file(navTarget, navBytes); navIcons[archiveName + "_" + state] = navTarget;
          }
        }
        var navSuffix = navMode.isNight ? "night" : "day";
        var style = navigationStyle({
          layoutMode: md3Config.useFloatingBottomBar === false ? "standard" : "floating",
          effectMode: md3Config.useFloatingBottomBarLiquidGlass === false ? "solid" : "glass",
          opacity: number(md3Config.bottomBarOpacity, 94)
        });
        navFolder.file("navigation.json", jsonText(Object.assign({}, style, {
          icons: navIcons, isNightMode: navMode.isNight, name: name, updatedAt: Date.now()
        })));
        await addComponent({ isNight: navMode.isNight, path: "navigation_bar_" + navSuffix + ".zip", type: "NAVIGATION_BAR" }, navZip);
        binding[(navMode.isNight ? "night" : "day") + "NavigationBar"] = { dirName: name, name: name };
      }
    }

    if (selectedAlbum) {
      for (var coverMode of [{ isNight: false, present: hasLight, images: selectedAlbum.lightImages || [] }, { isNight: true, present: hasDark, images: selectedAlbum.darkImages || [] }]) {
        if (!coverMode.present || !coverMode.images.length) continue;
        var coverZip = new JSZip();
        var collectionId = makeId();
        var coverFolder = coverZip.folder("export_" + name + "_" + Date.now());
        var coverImages = [];
        for (var albumIndex = 0; albumIndex < coverMode.images.length; albumIndex += 1) {
          var albumPath = coverMode.images[albumIndex].path;
          var albumBytes = await fileBytes(parsed.zip, albumPath);
          if (!albumBytes) continue;
          var collectionTarget = "images/cover_" + (albumIndex + 1) + "." + detectImageExtension(albumBytes, albumPath);
          coverFolder.file(collectionTarget, albumBytes); coverImages.push(collectionTarget);
        }
        if (!coverImages.length) continue;
        var coverSuffix = coverMode.isNight ? "night" : "day";
        coverFolder.file("collection.json", jsonText({ dirName: selectedAlbum.name || name, id: collectionId, images: coverImages, isNight: coverMode.isNight, mode: "random", name: selectedAlbum.name || name, updatedAt: Date.now() }));
        await addComponent({ isNight: coverMode.isNight, path: "cover_collection_" + coverSuffix + ".zip", type: "COVER_COLLECTION" }, coverZip);
        binding[(coverMode.isNight ? "night" : "day") + "CoverCollection"] = { dirName: collectionId, name: selectedAlbum.name || name };
      }
    }

    var appearance = { binding: binding, components: components, exportedAt: Date.now(), id: makeId(), name: name, version: 1 };
    if (!readerTarget) output.file("appearance_kit.json", jsonText(appearance));
    return { name: name, warnings: warnings, source: parsed, output: output, appearance: appearance, components: direct };
  }

  async function convertMd3ToArchive(themeInput, layoutInput, options) {
    var built = await buildMd3Appearance(themeInput, false);
    var name = built.name, warnings = built.warnings;
    var appearanceBytes = await generateThemeZip(built.output);
    var useTemplate = Boolean(options && options.layoutMode === "template");
    var parsedLayout = await parseLayout(layoutInput, warnings);
    var layout;
    if (useTemplate) {
      layout = await buildArchiveTemplateFromMd3(built.source, parsedLayout, name, warnings, options);
    } else {
      layout = await buildArchiveLayoutFromMd3(parsedLayout, name, options, warnings);
      if (parsedLayout) {
        if (Object.keys(parsedLayout.config).some(function (k) { return /^tip(Header|Footer)/.test(k) && [18,19,20].indexOf(Number(parsedLayout.config[k])) >= 0; })) {
          warnings.push("Archive 普通排版只显示单个预设栏位，组合文字和全书页码请优先使用阅读模板。");
        }
        if (!(options && options.includeHighlights === false) && parsedLayout.config.highlightRules && parsedLayout.config.highlightRules.length) warnings.push("MD3 高亮规则在 Archive 中没有完整对应功能，保留的字段可能被目标软件忽略。");
      }
    }
    return {
      name: name, warnings: warnings,
      files: [
        { name: name + " Archive 转换主题.zip", bytes: appearanceBytes, mime: "application/zip", role: "Archive 转换主题" },
        useTemplate
          ? { name: layout.name + " Archive 阅读模板.zip", bytes: layout.bytes, mime: "application/zip", role: "Archive 阅读模板" }
          : { name: layout.name + " Archive 阅读排版.zip", bytes: layout.bytes, mime: "application/zip", role: "Archive 阅读排版" }
      ]
    };
  }

  function fontMimeType(ext) {
    var lower = String(ext || "").toLowerCase();
    if (lower === "ttf") return "font/ttf";
    if (lower === "otf") return "font/otf";
    if (lower === "woff") return "font/woff";
    if (lower === "woff2") return "font/woff2";
    if (lower === "ttc") return "font/collection";
    return "application/octet-stream";
  }

  async function extractMd3FontsForExport(parsedTheme, md3LayoutParsed, fallbackName) {
    var fonts = [];
    var seenHashes = Object.create(null);
    var usedNames = Object.create(null);
    var prefix = safeName(fallbackName || (parsedTheme && parsedTheme.manifest && parsedTheme.manifest.name) || "MD3");

    async function collectFromZip(zip, preferredRefs, configPath) {
      if (!zip || !zip.files) return;
      var candidatePaths = [];
      var seenPaths = Object.create(null);
      function pushPath(p) {
        if (!p || seenPaths[p]) return;
        seenPaths[p] = true;
        candidatePaths.push(p);
      }
      if (Array.isArray(preferredRefs)) {
        for (var i = 0; i < preferredRefs.length; i += 1) {
          var ref = preferredRefs[i];
          if (!ref) continue;
          var found = resolveLayoutAsset(zip, ref, configPath);
          if (found && /\.(ttf|otf|woff2?|ttc)$/i.test(found)) pushPath(found);
        }
      }
      var allEntries = Object.keys(zip.files).filter(function (p) {
        return !zip.files[p].dir && /\.(ttf|otf|woff2?|ttc)$/i.test(p);
      }).sort();
      for (var j = 0; j < allEntries.length; j += 1) pushPath(allEntries[j]);

      for (var k = 0; k < candidatePaths.length; k += 1) {
        var path = candidatePaths[k];
        var bytes = await fileBytes(zip, path);
        if (!bytes || bytes.length < 32) continue;
        var hash = sha256Hex(bytes).toLowerCase();
        if (seenHashes[hash]) continue;
        seenHashes[hash] = true;
        var rawBase = basename(path) || "font.ttf";
        var dotIdx = rawBase.lastIndexOf(".");
        var rawStem = dotIdx > 0 ? rawBase.slice(0, dotIdx) : rawBase;
        var ext = dotIdx > 0 ? rawBase.slice(dotIdx + 1).toLowerCase() : "ttf";
        var cleanStem = safeName(rawStem, "font");
        if (/^(app|font|ui|default|text)$/i.test(cleanStem)) cleanStem = prefix + "_" + cleanStem;
        var finalName = cleanStem + "." + ext;
        var seqNum = 2;
        while (usedNames[finalName.toLowerCase()]) {
          finalName = cleanStem + "_" + seqNum + "." + ext;
          seqNum += 1;
        }
        usedNames[finalName.toLowerCase()] = true;
        fonts.push({ name: finalName, bytes: bytes, mime: fontMimeType(ext), role: "MD3 导出字体" });
      }
    }

    if (md3LayoutParsed && md3LayoutParsed.zip) {
      var lCfg = md3LayoutParsed.config || {};
      var lRefs = [];
      ["textFont","titleFont","headerFont","footerFont"].forEach(function (key) {
        if (lCfg[key]) lRefs.push(lCfg[key]);
      });
      if (Array.isArray(lCfg.highlightRules)) {
        for (var hi = 0; hi < lCfg.highlightRules.length; hi += 1) {
          if (lCfg.highlightRules[hi] && lCfg.highlightRules[hi].fontPath) lRefs.push(lCfg.highlightRules[hi].fontPath);
        }
      }
      await collectFromZip(md3LayoutParsed.zip, lRefs, md3LayoutParsed.configPath);
    }
    if (parsedTheme && parsedTheme.zip) {
      var tRefs = [];
      var appFont = parsedTheme.manifest && parsedTheme.manifest.assets && parsedTheme.manifest.assets["font.app"];
      if (appFont) tRefs.push(appFont);
      await collectFromZip(parsedTheme.zip, tRefs);
    }
    return fonts;
  }

  async function convertMd3ToReeden(themeInput, layoutInput, options) {
    return convertMd3ViaSchemas(themeInput, layoutInput, options, false);
  }
  async function convertMd3ViaSchemas(themeInput, layoutInput, options, toReadingo) {
    var includeHighlights = !(options && options.includeHighlights === false);
    var exportFonts = !toReadingo && Boolean(options && options.exportFonts === true);
    var built = await buildMd3Appearance(themeInput, toReadingo ? "Readingo" : "Reeden");
    var md3LayoutParsed = await parseLayout(layoutInput, built.warnings);
    // Keep the original asset paths and cached images. In particular, avoid
    // copying every font and unrelated file into a transient Archive layout.
    var layout = Object.assign({ zip: new JSZip() }, md3LayoutParsed || {}, {
      config: archiveConfigFromMd3(md3LayoutParsed, built.name, { includeHighlights: includeHighlights })
    });
    var redOptions = Object.assign({}, options || {}, {
      reedenHighlights: !toReadingo && includeHighlights && md3LayoutParsed ? await convertMd3HighlightRulesToReeden(md3LayoutParsed, built.warnings) : null,
      md3SystemTop: hasMd3SystemTop(md3LayoutParsed),
      md3Source: md3LayoutParsed && md3LayoutParsed.config
    });
    var reedenResult = await writeReaderTarget(built, layout, redOptions, built.warnings, toReadingo);
    var exportedFonts = [];
    if (exportFonts) {
      exportedFonts = await extractMd3FontsForExport(built.source, md3LayoutParsed, reedenResult.name || built.name);
      if (exportedFonts.length) {
        reedenResult.files = (reedenResult.files || []).concat(exportedFonts);
        reedenResult.warnings.push("已随 Reeden 主题同步导出 " + exportedFonts.length + " 个 MD3 字体文件（Reeden 需在本机手动导入字体）。");
      } else {
        reedenResult.warnings.push("该 MD3 主题/排版包中未包含自定义字体文件，未导出字体。");
      }
    }
    return reedenResult;
  }


  function readingoLegacyColor(theme, isNight, lightIndex, darkIndex, fallback) {
    var colors = theme && theme["2"] || {};
    return rgbaToArgb(colors[String(isNight ? darkIndex : lightIndex)], fallback);
  }
  function readingoModeColors(parsed, isNight) {
    var key = modeKey(isNight);
    var extMode = parsed.theme.androidExt && parsed.theme.androidExt[key];
    var colors = extMode && extMode.colors || {};
    return {
      brand: rgbaToArgb(colors.brand, readingoLegacyColor(parsed.theme, isNight, 5, 6, isNight ? "#FFCCCCCC" : "#FFFCA9BE")),
      background: rgbaToArgb(colors.background, readingoLegacyColor(parsed.theme, isNight, 7, 8, isNight ? "#FF131313" : "#FFF0F0F0")),
      surface: rgbaToArgb(colors.surface, readingoLegacyColor(parsed.theme, isNight, 13, 14, isNight ? "#131F1F1F" : "#3BFFE0E0")),
      surfaceElevated: rgbaToArgb(colors.surfaceElevated, readingoLegacyColor(parsed.theme, isNight, 15, 16, isNight ? "#FF343434" : "#FFFFFFFF")),
      textPrimary: rgbaToArgb(colors.textPrimary, readingoLegacyColor(parsed.theme, isNight, 19, 20, isNight ? "#FFCCCCCC" : "#FF303030")),
      textSecondary: rgbaToArgb(colors.textSecondary, readingoLegacyColor(parsed.theme, isNight, 21, 22, isNight ? "#FF787878" : "#FF666666")),
      textTertiary: rgbaToArgb(colors.textTertiary, readingoLegacyColor(parsed.theme, isNight, 23, 24, isNight ? "#FF4D4D4D" : "#FF999999")),
      onBrand: rgbaToArgb(colors.onBrand, readingoLegacyColor(parsed.theme, isNight, 25, 26, isNight ? "#FF303030" : "#FFFFFFFF")),
      divider: rgbaToArgb(colors.divider, readingoLegacyColor(parsed.theme, isNight, 27, 28, isNight ? "#FF716768" : "#FFCFC4C5")),
      outline: rgbaToArgb(colors.outline, readingoLegacyColor(parsed.theme, isNight, 29, 30, isNight ? "#3F000000" : "#3FFCA9BE"))
    };
  }
  // Readingo metadata packages use theme-prefixed dimensions and RGB strings.
  function normalizeReadingoConfig(c) {
    if (!c || c.fontSize != null || (c.bodyFontSize == null && c.themeLineSpacing == null)) return c;
    var size = number(c.bodyFontSize,17);
    function legacyColor(value, fallback) {
      return typeof value === "number" ? value : colorToSignedInt(String(value || "").replace(/^#?/,"#"),fallback);
    }
    var cfg = Object.assign({}, c, {
      name:c.title || c.name, fontSize:size, bgName:c.backgroundImage,
      charSpace:1 + Math.max(0,number(c.themeWordSpacing,0))/Math.max(1,size),
      linePadding:c.themeLineSpacing, paraPadding:c.themeParagraphSpacing,
      topPadding:c.themePaddingTop, bottomPadding:c.themePaddingBottom,
      leftPadding:c.themePaddingLeft, rightPadding:c.themePaddingRight,
      headerOffset:c.themeHeaderPaddingTop, footerOffset:Math.max(0,-number(c.themeFooterPaddingBottom,0)),
      headerPaddingLeft:c.themeHeaderPaddingLeft, headerPaddingRight:c.themeHeaderPaddingRight,
      footerPaddingLeft:c.themeFooterPaddingLeft, footerPaddingRight:c.themeFooterPaddingRight,
      bgColor:legacyColor(c.backgroundColor,"#FFFFFFFF"),
      titleColor:legacyColor(c.chapterTitleColor ?? c.textColor,"#FF303030"),
      showUnderline:!!c.showUnderline
    });
    ["headerColor","footerColor","textColor","highlightColor","chapterTitleColor"].forEach(function(k) {
      if (c[k] != null) cfg[k] = legacyColor(c[k],"#FF303030");
    });
    return cfg;
  }
  async function readingoModeInfo(parsed, isNight) {
    var key = modeKey(isNight);
    var extMode = parsed.theme.androidExt && parsed.theme.androidExt[key];
    var legacySettings = parsed.theme["3"] || {};
    var legacyBackgrounds = parsed.theme["4"] || {};
    var android = parsed.android || {};
    var meta = parsed.meta || {};
    var readerTheme = isNight ? (android.readerThemeDark || (android.readerTheme && android.readerTheme.darkConfigPath ? android.readerTheme : null) || meta.readerThemeDark || {}) : (android.readerTheme || meta.readerTheme || {});
    var configPath = isNight ? (readerTheme.darkConfigPath || readerTheme.filePath) : (readerTheme.lightConfigPath || readerTheme.filePath);
    configPath = resolveReadingoPath(parsed.zip, configPath, parsed.themePath);
    var readerConfig = configPath ? normalizeReadingoConfig(await readJson(parsed.zip, configPath)) : null;
    if (readerConfig && readerConfig.paragraphIndent == null) {
      var hint = /^orange-indent-v1\/([012])$/.exec(parsed.zip.file(configPath).comment || "");
      if (hint) readerConfig.paragraphIndent = Number(hint[1]);
    }
    var appBackgroundPath = extMode && extMode.backgroundImage || legacyBackgrounds[String(isNight ? 46 : 45)] || null;
    var metaBackgrounds = meta.appTheme && meta.appTheme.backgroundImageFiles || [];
    if (!appBackgroundPath && metaBackgrounds.length) {
      appBackgroundPath = metaBackgrounds.find(function (path) { return new RegExp(isNight ? "dark" : "light", "i").test(String(path)); }) || metaBackgrounds[isNight ? 0 : metaBackgrounds.length - 1];
    }
    appBackgroundPath = resolveReadingoPath(parsed.zip, appBackgroundPath);
    var readerBackgroundPath = isNight ? (readerTheme.backgroundImagePathDark || (readerTheme.lightConfigPath ? null : readerTheme.backgroundImagePath)) : (readerTheme.backgroundImagePathLight || readerTheme.backgroundImagePath);
    var localBackground = readerConfig && readerConfig.bgName;
    var requestedBackground = readerBackgroundPath || localBackground;
    readerBackgroundPath = resolveReadingoPath(parsed.zip, readerBackgroundPath, parsed.themePath) ||
      resolveReadingoPath(parsed.zip, localBackground, configPath);
    var tabProfile = isNight ? (android.tabBarProfileDark || meta.tabBarProfileDark || meta.tabBarProfile) : (android.tabBarProfileLight || meta.tabBarProfileLight || meta.tabBarProfile);
    var coverProfile = isNight ? (android.coverDark || meta.coverDark || meta.cover) : (android.coverLight || meta.coverLight || meta.cover);
    if (tabProfile && Array.isArray(tabProfile.files)) tabProfile = Object.assign({}, tabProfile, { files: tabProfile.files.map(function (path) { return resolveReadingoPath(parsed.zip, path); }).filter(Boolean) });
    if (coverProfile && Array.isArray(coverProfile.files)) coverProfile = Object.assign({}, coverProfile, { files: coverProfile.files.map(function (path) { return resolveReadingoPath(parsed.zip, path); }).filter(Boolean) });
    var hasLegacyMode = Object.prototype.hasOwnProperty.call(legacySettings, String(isNight ? 40 : 39));
    var present = Boolean(extMode || configPath || appBackgroundPath || readerBackgroundPath || tabProfile || coverProfile || hasLegacyMode);
    return { key: key, present: present, extMode: extMode || null, colors: readingoModeColors(parsed, isNight), appBackgroundPath: appBackgroundPath, readerConfig: readerConfig, readerBackgroundPath: readerBackgroundPath, missingReaderBackground: Boolean(requestedBackground && !readerBackgroundPath), tabProfile: tabProfile || null, coverProfile: coverProfile || null };
  }
  function readingoAppTheme(mode, isNight, ids) {
    var colors = mode.colors;
    var result = {
      primaryColor: colors.brand, backgroundColor: colors.background, foregroundColor: colors.textPrimary,
      mutedForegroundColor: colors.textSecondary, cardColor: colors.surfaceElevated, cardForegroundColor: colors.textPrimary,
      popoverColor: colors.surface, mutedColor: colors.textTertiary, borderColor: colors.outline,
      dividerColor: colors.divider, inputBackgroundColor: colors.surfaceElevated, inputBorderColor: colors.outline,
      accentColor: colors.brand, searchFieldBackgroundColor: colors.surfaceElevated, tabBackgroundColor: colors.surface,
      themeEffectType: "ripple"
    };
    if (ids.background) result.backgroundImage = ids.background;
    if (ids.cover) result.coverGalleryId = ids.cover;
    if (ids.navbar) result.navbarPackId = ids.navbar;
    if (ids.reader) result.readerColorSchemaId = ids.reader;
    return result;
  }
  // RSConfig uses the order in Readingo's own "reading information"
  // picker. It is independent of ReadTipType in both Legado variants.
  var readingoSlots = ["none","chapterName","bookName","pageInBookPercent","time","pageInBook",
    "pageInChapter","batteryPercentage","battery","batteryAndTimePercentage","chapterAndBookPage","batteryAndTime"];
  var readingoAllPages = "{page}/{total}  {bookPage}/{bookTotal}";
  function readingoField(slot, warnings) {
    var exact = readingoSlots.indexOf(slot.type);
    if (exact >= 0) return exact;
    if (slot.type === "totalProgress") return 3;
    if (slot.type === "timeAndBattery") return 11;
    if (/^pageInChapter(?:With)?Percent$/.test(slot.type)) return 6;
    if (slot.type === "pageInBookWithRemainingInChapter") return 10;
    if (slot.type === "pageInBookWithPercent") return 5;
    var text = slot.text || "";
    if (text === readingoAllPages) return 10;
    if (text === compositeSlots.pageAndTotal) return 3;
    if (text === compositeSlots.chapterRatio) return 1;
    var hasTime = /\{time(?:12)?\}/.test(text);
    if (/\{batteryNumber\}/.test(text)) return hasTime ? 9 : 7;
    if (/\{battery\}/.test(text)) return hasTime ? 11 : 8;
    if (/\{bookPage\}|\{bookTotal\}/.test(text)) return /\{page\}|\{total\}/.test(text) ? 10 : 5;
    var field = fallbackField(text);
    if (text.trim() && warnings) {
      var note = "Readingo 的页眉页脚只支持内置栏位，自定义文字和组合可能会简化。";
      if (!warnings.includes(note)) warnings.push(note);
    }
    return [0,1,4,8,6,3,3,2,11,9,7,1][field] || 0;
  }
  function readingoIndent(value) {
    // Readingo 1.61 keeps indentation in the global reader preferences,
    // not in RSConfig. Fresh installs default to two character cells.
    if (value == null) return "\u3000\u3000";
    if (value === "single" || value === "\u3000" || value === 1) return "\u3000";
    if (value === true || value === "defaults" || value === "\u3000\u3000" || value === 2) return "\u3000\u3000";
    return "";
  }
  function readingoLayoutToReeden(config, hasBackground) {
    config = config || {};
    var physicalLayout = physicalLayoutFromReadingo(config);
    var fontSize = physicalLayout.textSizeSp;
    var headerFontSize = physicalLayout.header.fontSizeSp;
    var footerFontSize = physicalLayout.footer.fontSizeSp;
    var headerPadding = verticalPaddingForTarget(physicalLayout.header, headerFontSize, "header");
    var footerPadding = verticalPaddingForTarget(physicalLayout.footer, footerFontSize, "footer");
    var layout = defaultReedenLayout({
      textSize: fontSize, letterSpacing: physicalLayout.letterSpacingEm, lineSpacingExtra: 10 + spacingExtraToScale(fontSize, physicalLayout.normalLineExtraDp),
      paragraphSpacing: spacingExtraToScale(fontSize, physicalLayout.paragraphEndExtraDp), paragraphIndent: readingoIndent(config.paragraphIndent), paddingTop: physicalLayout.bodyPaddingDp.top,
      paddingBottom: physicalLayout.bodyPaddingDp.bottom, paddingLeft: physicalLayout.bodyPaddingDp.left, paddingRight: physicalLayout.bodyPaddingDp.right,
      headerMode: physicalLayout.header.visible ? 1 : 2, footerMode: physicalLayout.footer.visible ? 0 : 1,
      headerPaddingTop: headerPadding.top, headerPaddingBottom: headerPadding.bottom, headerPaddingLeft: headerPadding.left, headerPaddingRight: headerPadding.right,
      footerPaddingTop: footerPadding.top, footerPaddingBottom: footerPadding.bottom, footerPaddingLeft: footerPadding.left, footerPaddingRight: footerPadding.right,
      // The native Readingo fields below are applied after layout defaults.
      underlineMode: (config.showBodyUnderline ?? config.showUnderline) === true ? 1 : 0, textBold: config.isFakeBoldText ? 700 : 0, pageAnim: 1
    }, hasBackground, {});
    layout.statusBarFontSize = number(config.headerFontSize || config.footerFontSize, 12);
    layout.headerStatusBarFontSize = headerFontSize;
    layout.footerStatusBarFontSize = footerFontSize;
    layout.lineSpacing = preciseLayoutValue(Math.max(0, estimatedTextHeight(fontSize) + physicalLayout.normalLineExtraDp - fontSize), 10);
    layout.paragraphSpacing = preciseLayoutValue(layout.lineSpacing + physicalLayout.paragraphEndExtraDp, layout.lineSpacing);
    layout.letterSpacing = preciseLayoutValue(physicalLayout.letterSpacingEm * fontSize, 0);
    layout.titleMarginTop = number(config.chapterTitleTopSpacing ?? config.themeChapterTitleSpacing, 0);
    layout.titlePaddingBottom = number(config.chapterTitleBottomSpacing ?? layout.titlePaddingBottom, 20);
    if (config.chapterTitleFakeBoldText != null) {
      layout.titleBoldEnabled = true;
      layout.titleFontBold = config.chapterTitleFakeBoldText ? 7 : 4;
    }
    layout.lineUnderlineExcludeTitle = !(config.showChapterTitleUnderline ?? config.showUnderline);
    layout.titleAlign = ["center","right"].includes(config.chapterTitleAlignment) ? config.chapterTitleAlignment : "left";
    layout.titleFontSizeDiff = layout.txtTitleFontSizeDiff = config.chapterTitleFontSize > 0 ? config.chapterTitleFontSize - fontSize : 0;
    layout.lineUnderlineHeight = Math.max(.1,number(config.lineStyle && config.lineStyle.lineWidth,1));
    if (layout.lineUnderlineStyle !== "none" && config.lineStyle && config.lineStyle.followTextColor === false && typeof config.lineStyle.startColor === "number") {
      var ulArgb = signedColorToArgb(config.lineStyle.startColor, null);
      if (ulArgb) {
        layout.lineUnderlineOpacity = alphaPercent(ulArgb, 40);
        layout.lineUnderlineColor = "#FF" + ulArgb.slice(3);
      }
    }
    layout.useTopSafeArea = physicalLayout.header.visible;
    layout.headerPaddingTop = number(config.headerOffset,0);
    layout.footerPaddingBottom = number(config.footerOffset,0);
    layout.headerPaddingBottom = layout.footerPaddingTop = 0;
    ["Header","Footer"].forEach(function(prefix){
      slotNames.forEach(function(side){
        var type = readingoSlots[Number(config[prefix.toLowerCase()+side])] || "none";
        var custom = type === "chapterAndBookPage" ? readingoAllPages : compositeSlots[type];
        layout["statusItemType"+prefix+side] = custom ? "custom" : type;
        layout["customTemplate"+prefix+side] = custom || "";
      });
    });
    return layout;
  }
  async function readingoIcon(bytes,path) {
    var ext = detectImageExtension(bytes,path);
    if (ext === "svg" && typeof document !== "undefined" && typeof Image !== "undefined") {
      try {
        var image = new Image();
        image.src = "data:image/svg+xml;base64," + bytesToBase64(bytes);
        await image.decode();
        var canvas = document.createElement("canvas");
        canvas.width = canvas.height = 256;
        var scale = 256 / Math.max(1,image.naturalWidth,image.naturalHeight);
        var w = image.naturalWidth * scale, h = image.naturalHeight * scale;
        if (w && h) {
          canvas.getContext("2d").drawImage(image,(256-w)/2,(256-h)/2,w,h);
          var blob = await new Promise(function(resolve){canvas.toBlob(resolve,"image/png");});
          if (blob) return {bytes:new Uint8Array(await blob.arrayBuffer()),ext:"png"};
        }
      } catch (_) { /* Preserve the original format if the renderer cannot decode it. */ }
    }
    return {bytes:bytes,ext:ext === "img" ? "png" : ext};
  }
  async function copyReadingoNavbarToReeden(parsed, mode, output, base, isNight) {
    var files = mode.tabProfile && mode.tabProfile.files || [];
    var byName = {};
    files.forEach(function (path) { byName[basename(path).toLowerCase()] = path; });
    var mappings = {
      home: ["shelf", "bookshelf", "home"], bookshelf: ["library", "bookshelf"], feature: ["library", "explore", "feature"],
      statistics: ["statistic", "statistics"], notes: ["mine", "my", "notes"], settings: ["mine", "my", "settings"]
    };
    function findTabPath(tokens, state) {
      var stateSuffix = "_" + state.toLowerCase();
      var names = Object.keys(byName);
      for (var name of names) {
        if (name.indexOf(stateSuffix) < 0) continue;
        if (tokens.some(function (token) { return name.indexOf("_" + token + stateSuffix) >= 0 || name.indexOf(token + stateSuffix) >= 0; })) return byName[name];
      }
      var legacyCandidates = tokens.map(function (token) { return "icon_" + token + stateSuffix + ".png"; });
      for (var candidate of legacyCandidates) if (byName[candidate]) return byName[candidate];
      return findFilePath(parsed.zip, function (entry) {
        var lower = entry.toLowerCase();
        return lower.indexOf("android/tab/" + mode.key + "/") === 0 && legacyCandidates.indexOf(basename(lower)) >= 0;
      });
    }
    var count = 0;
    for (var reedenName of Object.keys(mappings)) {
      var normalPath = findTabPath(mappings[reedenName], "normal");
      var selectedPath = findTabPath(mappings[reedenName], "selected") || normalPath;
      for (var state of ["normal","selected"]) {
        var path = state === "normal" ? normalPath : selectedPath;
        var bytes = await fileBytes(parsed.zip,path);
        if (!bytes) continue;
        var icon = await readingoIcon(bytes,path);
        output.file(joinPath(base,reedenName+"_"+state+"."+icon.ext),icon.bytes);
        count++;
      }
    }
    if (count) output.file(joinPath(base, "meta.json"), compactJson({ name: mode.tabProfile && mode.tabProfile.name || "Readingo " + modeLabel(isNight), matchMode: "byType", isNight: isNight }));
    return count;
  }
  async function copyReadingoCoversToReeden(parsed, mode, output, base, isNight) {
    var files = mode.coverProfile && mode.coverProfile.files || [];
    var count = 0;
    for (var path of files) {
      var bytes = await fileBytes(parsed.zip, path);
      if (!bytes) continue;
      output.file(joinPath(base, String(count + 1) + "." + detectImageExtension(bytes, path)), bytes); count += 1;
    }
    if (count) output.file(joinPath(base, "meta.json"), compactJson({ name: mode.coverProfile && mode.coverProfile.name || "Readingo " + modeLabel(isNight), transparentOptimization: true, isNight: isNight }));
    return count;
  }
  async function schemasFromReadingo(input, options) {
    var parsed = await loadReadingo(input, options && options.password);
    var name = safeName(parsed.theme["1"] || parsed.theme.name || "Readingo 转换主题");
    var output = new JSZip(); var theme = { name: name }; var warnings = [];
    var readers = [];
    var readingo = {};
    var modeCount = 0;
    for (var isNight of [false, true]) {
      var mode = await readingoModeInfo(parsed, isNight);
      if (!mode.present) continue;
      modeCount += 1;
      var key = mode.key;
      var ids = { background: null, cover: makeReedenId(), navbar: makeReedenId(), reader: makeReedenId() };
      var appBackground = await fileBytes(parsed.zip, mode.appBackgroundPath);
      if (appBackground) { output.file(key + "/theme_bg.img", appBackground); ids.background = makeAssetId(); }
      var navbarBase = "navbar_pack/" + ids.navbar;
      if (!await copyReadingoNavbarToReeden(parsed, mode, output, navbarBase, isNight)) ids.navbar = null;
      var coverBase = "cover_gallery/" + ids.cover;
      if (!await copyReadingoCoversToReeden(parsed, mode, output, coverBase, isNight)) ids.cover = null;
      if (mode.missingReaderBackground) warnings.push("Readingo " + modeLabel(isNight) + "阅读背景缺失或存在无法区分的同名图片，已使用背景色。");
      var readerBackground = await fileBytes(parsed.zip, mode.readerBackgroundPath);
      if (mode.readerConfig || readerBackground) {
        var readerBase = "reader_schema/" + ids.reader;
        if (readerBackground) output.file(joinPath(readerBase, "bg.img"), readerBackground);
        var layout = readingoLayoutToReeden(mode.readerConfig, Boolean(readerBackground));
        var timestamp = Date.now();
        var readerName = safeName(mode.readerConfig && mode.readerConfig.name || name + (isNight ? " 夜间" : " 日间"));
        var colorSchema = {
          id: makeReedenId(), updateAt: timestamp, createAt: timestamp, name: readerName, encrypted: null, hidden: false, builtin: false,
          backgroundColor: signedColorToArgb(mode.readerConfig && mode.readerConfig.bgColor, mode.colors.background),
          backgroundImageUrl: readerBackground ? makeAssetId() : null, backgroundImageOpacity: 1,
          textColor: signedColorToArgb(mode.readerConfig && mode.readerConfig.textColor, mode.colors.textPrimary),
          primaryColor: signedColorToArgb(mode.readerConfig ? (mode.readerConfig.highlightColor ?? mode.readerConfig.titleColor) : undefined, mode.colors.brand),
          layoutConfig: null, boundHighlightRuleIds: null, statusBarFontColorMode: 0, statusBarFontColor: null,
          headerStatusBarFontColor: signedColorToArgb(mode.readerConfig?.headerColor, mode.colors.textPrimary), footerStatusBarFontColor: signedColorToArgb(mode.readerConfig?.footerColor, mode.colors.textPrimary), popupBackgroundColor: null,
          backgroundImageFit: readerBackground ? "fill" : null, backgroundImageBlur: 0, sortOrder: -1, groupId: null, themeMode: key
        };
        var config = mode.readerConfig || {};
        if (mode.readerConfig) readingo[key] = config;
        var typography = "";
        if (Number(config.chapterTitleCharSpace) > 0) {
          typography += "letter-spacing: " + preciseLayoutValue(Number(config.chapterTitleCharSpace) - 1, 0) + "em;";
        }
        if (config.chapterTitleLineSpacing != null && Number(config.chapterTitleLineSpacing) >= 0) {
          var size = Math.max(1, reedenSize(layout) + number(layout.txtTitleFontSizeDiff, 0));
          typography += "line-height: " + preciseLayoutValue(readingoRowRatio + Number(config.chapterTitleLineSpacing) / size, 1.1) + ";";
        }
        var binding = bindReaderTitle(layout, config.chapterTitleColor ?? config.titleColor, colorSchema.textColor, readerName,
          false, null, false, typography);
        var note = nativePitchNote(layout);
        if (layout.useTopSafeArea !== false && hasReadingoStatus(config, "Header")) note += "/system-top/" + layout.headerPaddingTop;
        readers.push({ base: readerBase, layout: layout, schema: colorSchema, title: binding, comment: note });
      } else ids.reader = null;
      theme[key] = readingoAppTheme(mode, isNight, ids);
    }
    if (!modeCount) throw new Error("Readingo 主题包中没有可识别的日间或夜间主题。");
    writeReaderSchemas(output, readers);
    if (theme.light?.navbarPackId || theme.dark?.navbarPackId) {
      warnings.push("Readingo 的四个底栏入口已按功能映射，书架与发现、笔记与设置分别共用图标。");
    }
    return { zip:output, theme:theme, warnings:warnings, readingo:readingo };
  }
  async function convertReadingoToReeden(input, options) {
    var src = await schemasFromReadingo(input, options);
    return writeReeden(src.zip, src.theme, src.warnings);
  }
  function makeReadingoShortId() { return (Date.now().toString(16) + Math.floor(Math.random() * 0xffff).toString(16)).slice(-11); }
  function readingoColorsFromReeden(source, isNight) {
    var brand = toArgb(source.primaryColor || source.accentColor, 255, isNight ? "#FFCCCCCC" : "#FFFCA9BE");
    var background = toArgb(source.backgroundColor, 255, isNight ? "#FF131313" : "#FFF0F0F0");
    var foreground = toArgb(source.foregroundColor, 255, isNight ? "#FFCCCCCC" : "#FF303030");
    var secondary = toArgb(source.mutedForegroundColor, 255, isNight ? "#FF787878" : "#FF666666");
    var tertiary = toArgb(source.mutedColor, 255, isNight ? "#FF4D4D4D" : "#FF999999");
    return {
      brand: argbToRgba(brand), rateColor: argbToRgba(source.accentColor || brand), background: argbToRgba(background),
      surface: argbToRgba(source.popoverColor || source.tabBackgroundColor || background), surfaceElevated: argbToRgba(source.cardColor || background),
      textPrimary: argbToRgba(foreground), textSecondary: argbToRgba(secondary), textTertiary: argbToRgba(tertiary),
      onBrand: argbToRgba(brightness(brand) > 145 ? "#FF303030" : "#FFFFFFFF"), divider: argbToRgba(source.dividerColor || source.borderColor || tertiary),
      outline: argbToRgba(source.borderColor || brand)
    };
  }
  function reedenLayoutToReadingo(layout, schema, name, warnings) {
    if (warnings && layout.paragraphIndent != null && layout.paragraphIndent !== "defaults") {
      var indentNote = "Readingo 的首行缩进由全局阅读设置控制，导入后请按原主题调整。";
      if (!warnings.includes(indentNote)) warnings.push(indentNote);
    }
    function readingoTip(prefix, side) {
      return readingoField(redSlot(layout, prefix, side), warnings);
    }
    layout = layout || {}; schema = schema || {};
    var physicalLayout = physicalLayoutFromReeden(layout);
    var headerFontSize = physicalLayout.header.fontSizeSp;
    var footerFontSize = physicalLayout.footer.fontSizeSp;
    var headerLeft = readingoTip("Header", "Left");
    var headerCenter = readingoTip("Header", "Center");
    var headerRight = readingoTip("Header", "Right");
    var footerLeft = readingoTip("Footer", "Left");
    var footerCenter = readingoTip("Footer", "Center");
    var footerRight = readingoTip("Footer", "Right");
    var headerVisible = Boolean(headerLeft || headerCenter || headerRight);
    var footerVisible = Boolean(footerLeft || footerCenter || footerRight);
    var rawHeaderTop = preciseLayoutValue(layout.headerPaddingTop, 0);
    var rawHeaderBottom = preciseLayoutValue(layout.headerPaddingBottom, 0);
    var rawFooterTop = preciseLayoutValue(layout.footerPaddingTop, 0);
    var rawFooterBottom = preciseLayoutValue(layout.footerPaddingBottom, 0);
    var headerOffset = headerVisible ? Math.max(0, rawHeaderTop) : 0;
    var footerOffset = footerVisible ? Math.max(0, rawFooterBottom) : 0;
    var headerBodyExtra = headerVisible ? Math.max(0, rawHeaderBottom) : Math.max(0, rawHeaderTop + rawHeaderBottom);
    var footerBodyExtra = footerVisible ? Math.max(0, rawFooterTop) : Math.max(0, rawFooterTop + rawFooterBottom);
    var headerPads = physicalLayout.header.paddingDp;
    var footerPads = physicalLayout.footer.paddingDp;
    var titleMetrics = nativeTitleMetrics(layout, schema);
    var resolvedTitleAlign = resolvedReedenTitleAlign(layout, schema);
    var showUnderline = /^(solid|dashed|dotted)$/.test(layout.lineUnderlineStyle);
    var hasCustomUnderline = showUnderline && (
      Boolean(layout.lineUnderlineColor) ||
      (layout.lineUnderlineOpacity != null && number(layout.lineUnderlineOpacity, 100) < 100)
    );
    var underlineBase = layout.lineUnderlineColor || schema.textColor || "#FF303030";
    var underlineHex = hasCustomUnderline ? underlineArgb(underlineBase, layout.lineUnderlineOpacity) : null;
    var underlineInt = underlineHex ? colorToSignedInt(underlineHex) : -3355444;
    var extra = physicalLayout.textSizeSp * (readingoRowRatio - 1);
    var line = defaultSpacing(layout.lineSpacing) ? 10 : Math.max(0, number(layout.lineSpacing, 10) - extra);
    var para = defaultSpacing(layout.paragraphSpacing) ? line : Math.max(0, number(layout.paragraphSpacing, line) - extra);
    var leading = titleMetrics.lineHeight || (layout.md3TitleLines ? nativeLineRatio * layout.md3TitleLines.extra / 10 : 0);
    var tracking = titleMetrics.tracking ?? (layout.md3TitleLines ? physicalLayout.letterSpacingEm : null);
    var primary = schema.primaryColor || "#FF315F4C";
    var titleInk = colorToSignedInt(reedenTitleColor(schema) || schema.textColor, "#FF303030");
    return {
      backgroundImageDrawMode:2, useIndependentStyle:true, followGlobalBodyFontSettings:false, themeSource:2, themeType:3,
      isBackgroundScrollable:false, horizontalSwipeTextFollowBackground:false,
      headerColor:colorToSignedInt(schema.headerStatusBarFontColor || schema.textColor,"#FF303030"),
      footerColor:colorToSignedInt(schema.footerStatusBarFontColor || schema.textColor,"#FF303030"),
      highlightColor:colorToSignedInt(primary), selectionColor:colorToSignedInt(primary),
      selectedTextColor:brightness(primary)>145 ? -16777216 : -1,
      themeChapterTitleSpacing: titleMetrics.top,
      chapterTitleTopSpacing: titleMetrics.top,
      chapterTitleBottomSpacing: titleMetrics.bottom,
      chapterTitleFakeBoldText: (titleMetrics.weight || number(layout.textFontWeight, 4) * 100) >= 700,
      chapterTitleColor: titleInk,
      chapterTitleAlignment:["center","right"].includes(resolvedTitleAlign) ? resolvedTitleAlign : "left",
      chapterTitleFontSize: Math.max(1, titleMetrics.size),
      chapterTitleCharSpace: tracking == null ? undefined : preciseLayoutValue(Math.max(.1, 1 + tracking), 1),
      chapterTitleLineSpacing: leading ? Math.max(0, Math.round((leading - readingoRowRatio) * titleMetrics.size)) : undefined,
      bgColor: colorToSignedInt(schema.backgroundColor, "#FF333344"), bgName: name + ".png", bottomPadding: preciseLayoutValue(physicalLayout.bodyPaddingDp.bottom + footerBodyExtra, 16), brightness: 0,
      chapterTitleShadowDx: 1, chapterTitleShadowDy: 1, chapterTitleShadowRadius: 0, charSpace: Math.max(0.1, Math.round((1 + physicalLayout.letterSpacingEm)*1000000)/1000000), deletable: true,
      fontFamily: "", fontSize: physicalLayout.textSizeSp, footerCenter: footerCenter, footerFontSize: footerFontSize,
      footerLeft: footerLeft, footerOffset: footerOffset, footerPaddingLeft: preciseLayoutValue(footerPads.left, 0),
      footerPaddingRight: preciseLayoutValue(footerPads.right, 0), footerRight: footerRight,
      headerCenter: headerCenter, headerFontSize: headerFontSize, headerLeft: headerLeft,
      headerOffset: headerOffset, headerPaddingLeft: preciseLayoutValue(headerPads.left, 0), headerPaddingRight: preciseLayoutValue(headerPads.right, 0),
      headerRight: headerRight, isFakeBoldText: number(layout.textFontWeight, 4) >= 7,
      leftPadding: preciseLayoutValue(physicalLayout.bodyPaddingDp.left, 24), linePadding: line,
      lineStyle: { colorIndex: 0, distance: 5, dx1: 5, dx2: 10, dy1: 0, endColor: underlineInt, followTextColor: !underlineHex, highlightCornerRadius: 0, highlightGlowStrength: 0, highlightHorizontalPadding: 0, highlightVerticalOffset: 0, lineWidth: Math.max(.1,number(layout.lineUnderlineHeight,1)), startColor: underlineInt, type: 2 },
      maskOnReader: true, mode: 0, name: name, paraPadding: para, rightPadding: preciseLayoutValue(physicalLayout.bodyPaddingDp.right, 24), screenOnTime: 0,
      selectedBackgroundColor: colorToSignedInt(schema.primaryColor, "#FF315F4C"), showUnderline: showUnderline,
      showBodyUnderline: showUnderline, showChapterTitleUnderline: showUnderline && layout.lineUnderlineExcludeTitle === false,
      textColor: colorToSignedInt(schema.textColor, "#FF303030"), textShadowDx: 1, textShadowDy: 1, textShadowRadius: 0,
      titleColor: titleInk, topPadding: preciseLayoutValue(physicalLayout.bodyPaddingDp.top + headerBodyExtra, 16)
    };
  }
  async function writeReadingoTabs(parsed, source, output, key, profileName) {
    var base = reedenNavbarBase(parsed, source.navbarPackId);
    if (!base) return null;
    var metaPath = joinPath(base,"meta.json");
    var meta = parsed.zip.file(metaPath) ? await readJson(parsed.zip,metaPath) : {};
    var order = ["home","bookshelf","feature","statistics","notes","settings"];
    var mapping = { shelf:["home"], library:["feature","bookshelf"], statistic:["statistics"], my:["settings","notes"] };
    var files = [];
    for (var target of Object.keys(mapping)) {
      for (var candidate of mapping[target]) {
        var slot = order.indexOf(candidate);
        var selected = await findReedenNavbarIcon(parsed.zip,base,candidate,"selected",slot,meta);
        var normal = await findReedenNavbarIcon(parsed.zip,base,candidate,"normal",slot,meta) || selected;
        if (!normal) continue;
        for (var state of ["normal","selected"]) {
          var icon = state === "normal" ? normal : selected;
          if (!icon) continue;
          var encoded = await readingoIcon(icon.bytes,icon.path);
          var path = "android/tab/" + key + "/icon_" + target + "_" + state + "." + encoded.ext;
          output.file(path,encoded.bytes);
          files.push(path);
        }
        break;
      }
    }
    return files.length ? { files: files, name: profileName } : null;
  }
  async function writeReadingoCovers(parsed, source, output, coverId, profileName) {
    var base = reedenBase(parsed, "cover_gallery", source.coverGalleryId, "meta.json");
    if (!base) return null;
    var paths = Object.keys(parsed.zip.files).filter(function (path) { return !parsed.zip.files[path].dir && dirname(path) === base && basename(path).toLowerCase() !== "meta.json"; }).sort(function (left, right) { return left.localeCompare(right, "zh-CN", { numeric: true }); });
    var files = [];
    for (var index = 0; index < paths.length; index += 1) {
      var bytes = await fileBytes(parsed.zip, paths[index]);
      var path = "android/covers/" + coverId + "/cover_" + (index + 1) + "." + detectImageExtension(bytes, paths[index]); output.file(path, bytes); files.push(path);
    }
    return files.length ? { files: files, name: profileName } : null;
  }
  function addReadingoLegacyMode(theme, colors, isNight, backgroundPath) {
    var colorMap = theme["2"] || (theme["2"] = {}); var settings = theme["3"] || (theme["3"] = {}); var backgrounds = theme["4"] || (theme["4"] = {});
    var indices = isNight ? { brand: 6, background: 8, surface: 14, surfaceElevated: 16, textPrimary: 20, textSecondary: 22, textTertiary: 24, onBrand: 26, divider: 28, outline: 30 } : { brand: 5, background: 7, surface: 13, surfaceElevated: 15, textPrimary: 19, textSecondary: 21, textTertiary: 23, onBrand: 25, divider: 27, outline: 29 };
    Object.keys(indices).forEach(function (key) { colorMap[String(indices[key])] = colors[key]; });
    settings[String(isNight ? 40 : 39)] = 1; settings[String(isNight ? 42 : 41)] = true; settings[String(isNight ? 44 : 43)] = brightness(rgbaToArgb(colors.background)) > 145 ? "light" : "dark";
    if (backgroundPath) backgrounds[String(isNight ? 46 : 45)] = backgroundPath;
  }
  async function convertReedenToReadingo(input, options) {
    var parsed = await loadReeden(input, options);
    /* YueMei: allow RED10 conversion */
    return writeReadingo(parsed, []);
  }
  async function writeReadingo(parsed, warnings, md3Source) {
    var name = safeName(parsed.theme.name || "Reeden 转换主题");
    var output = new JSZip(); output.file("theme.json",""); output.file("android.json","");
    var themeId = makeReadingoShortId();
    var theme = { "0": themeId, "1": name, "2": {}, "3": {}, "4": {}, ver: 1, platform: "android", androidExt: { ver: 2, creator: "", intro: "", extra: {} } };
    var android = { platform: "android", ver: 2 }; var modeCount = 0;
    for (var isNight of [false, true]) {
      var key = modeKey(isNight); var source = parsed.theme[key]; if (!source) continue; modeCount += 1;
      var profileName = name + (isNight ? "-夜间" : ""); var colors = readingoColorsFromReeden(source, isNight);
      var appBackground = await fileBytes(parsed.zip, key + "/theme_bg.img");
      var appBackgroundPath = null;
      if (appBackground) { appBackgroundPath = themeId + "_" + key + ".bg"; output.file(appBackgroundPath, appBackground); }
      theme.androidExt[key] = { colors: colors, settings: { coverOpacity: 1, cardShowsBorder: true, lightStatusBar: brightness(rgbaToArgb(colors.background)) > 145, statusBarStyle: brightness(rgbaToArgb(colors.background)) > 145 ? "light" : "dark" } };
      if (appBackgroundPath) theme.androidExt[key].backgroundImage = appBackgroundPath;
      addReadingoLegacyMode(theme, colors, isNight, appBackgroundPath);
      var coverId = makeId(); var coverProfile = await writeReadingoCovers(parsed, source, output, coverId, profileName);
      if (coverProfile) { android[isNight ? "coverDark" : "coverLight"] = coverProfile; theme.androidExt.extra[isNight ? "themeCoverSetDark" : "themeCoverSetLight"] = "uid:" + coverId; if (!theme.androidExt.extra.themeCoverSet) theme.androidExt.extra.themeCoverSet = "uid:" + coverId; }
      var tabId = makeReadingoShortId(); var tabProfile = await writeReadingoTabs(parsed, source, output, key, profileName);
      if (tabProfile) { android[isNight ? "tabBarProfileDark" : "tabBarProfileLight"] = tabProfile; theme.androidExt.extra[isNight ? "themeTabSchemeDark" : "themeTabSchemeLight"] = "id:" + tabId; if (!theme.androidExt.extra.themeTabScheme) theme.androidExt.extra.themeTabScheme = "id:" + tabId; }
      theme.androidExt.extra[isNight ? "shelfHeaderImageDarkID" : "shelfHeaderImageLightID"] = "none";
      if (!theme.androidExt.extra.shelfHeaderImageID) theme.androidExt.extra.shelfHeaderImageID = "none";
      var readerMode = await loadReedenReaderMode(parsed, isNight, warnings);
      if (readerMode && readerMode.schema) {
        var readerBaseName = safeName(readerMode.schema.name || name);
        var readerName = isNight ? safeName(readerBaseName + "_dark") : readerBaseName;
        if (isNight && android.readerTheme && android.readerTheme.lightConfigName === readerName) readerName += "_dark";
        var configPath = "android/reader/config_" + key + ".json";
        var backgroundPath = null;
        if (readerMode.image) {
          var normalizedReaderBackground = { bytes:readerMode.image, extension:detectImageExtension(readerMode.image,"bg.img") };
          var backgroundExtension = normalizedReaderBackground.extension === "img" ? "png" : normalizedReaderBackground.extension;
          // Both manifest and config can point to the same file.
          backgroundPath = "android/reader/" + readerName + "." + backgroundExtension;
          output.file(backgroundPath, normalizedReaderBackground.bytes);
        }
        var readingoConfig = reedenLayoutToReadingo(readerMode.layout, readerMode.schema, readerName, warnings);
        // Readingo 1.61 skips the whole reader component on fractional
        // integer dimensions, while still importing the application skin.
        // RSConfig uses Float for fontSize and charSpace but Int for
        // page margins, status typography, offsets and reading gaps.
        ["linePadding","paraPadding","leftPadding","rightPadding","topPadding","bottomPadding",
          "headerFontSize","footerFontSize","headerOffset","footerOffset",
          "headerPaddingLeft","headerPaddingRight","footerPaddingLeft","footerPaddingRight"].forEach(function(key) {
          readingoConfig[key] = Math.round(readingoConfig[key]);
        });
        if (md3Source) alignReadingoBox(readingoConfig, md3Source, true);
        readingoConfig.bgName = backgroundPath ? basename(backgroundPath) : "";
        if (readerMode.schema.boundHighlightRuleIds && readerMode.schema.boundHighlightRuleIds.length && !warnings.some(function (w) {return w.indexOf("正则高亮装饰框")>=0;}))
          warnings.push("Readingo 阅读配置可保留高亮颜色，无法直接使用 Reeden 正则高亮装饰框。");
        var indent = readerIndent(readerMode.layout.paragraphIndent).length;
        output.file(configPath, compactJson(readingoConfig), indent === 2 ? {} : {comment:"orange-indent-v1/" + indent});
        if (!android.readerTheme) android.readerTheme = { name: name };
        android.readerTheme[isNight ? "darkConfigName" : "lightConfigName"] = readerName;
        android.readerTheme[isNight ? "darkConfigPath" : "lightConfigPath"] = configPath;
        if (backgroundPath) android.readerTheme[isNight ? "backgroundImagePathDark" : "backgroundImagePathLight"] = backgroundPath;
        theme.androidExt.extra[isNight ? "themeReaderConfigDark" : "themeReaderConfigLight"] = readerName;
      }
    }
    if (!modeCount) throw new Error("Reeden .red 主题包中没有日间或夜间主题。");
    // Readingo 1.61 rejects a dark-only package before presenting the resource picker.
    // Reuse the original palette and assets instead of inventing a second color scheme.
    if (!theme.androidExt.light && theme.androidExt.dark) {
      var dark = theme.androidExt.dark;
      theme.androidExt.light = dark;
      addReadingoLegacyMode(theme, dark.colors, false, dark.backgroundImage);
      var extra = theme.androidExt.extra;
      if (android.coverDark) {
        android.coverLight = android.coverDark;
        extra.themeCoverSetLight = extra.themeCoverSetDark;
      }
      if (android.tabBarProfileDark) {
        android.tabBarProfileLight = android.tabBarProfileDark;
        extra.themeTabSchemeLight = extra.themeTabSchemeDark;
      }
      extra.shelfHeaderImageLightID = extra.shelfHeaderImageDarkID;
      var reader = android.readerTheme;
      if (reader && reader.darkConfigPath) {
        reader.lightConfigName = reader.darkConfigName;
        reader.lightConfigPath = reader.darkConfigPath;
        if (reader.backgroundImagePathDark) reader.backgroundImagePathLight = reader.backgroundImagePathDark;
        extra.themeReaderConfigLight = extra.themeReaderConfigDark;
      }
      warnings.push("Readingo 需要日间主题，已将原有夜间配色同时用于日间。");
    }
    // A shared fallback is used for *either* missing side on Android. Keep a
    // plain day/night background plain if only the other scheme has artwork.
    var rt = android.readerTheme;
    if (rt && (!rt.lightConfigPath || !rt.darkConfigPath || (rt.backgroundImagePathLight && rt.backgroundImagePathDark))) {
      rt.backgroundImagePath = rt.backgroundImagePathLight || rt.backgroundImagePathDark;
    }
    theme.androidExt.extra.themeAppFont = "";
    output.file("theme.json", compactJson(theme)); output.file("android.json", compactJson(android));
    if (android.tabBarProfileLight || android.tabBarProfileDark) warnings.push("Readingo 仅支持四个底栏入口，已匹配书架、书库、统计和我的图标。");
    if (parsed.trailer && parsed.trailer.length) output.file("themeshare-watermark.bin", parsed.trailer);
    var payload = await generateThemeZip(output);
    return { name: name, warnings: Array.from(new Set(warnings)), files: [{ name: name + ".rgshare", bytes: payload, mime: "application/octet-stream", role: "Readingo 主题" }] };
  }
  async function convertReadingoToArchive(input, options) {
    var src = await schemasFromReadingo(input, options);
    return archiveFromSchemas(src, options, src.warnings, false);
  }
  async function convertReadingoToMd3(input, options) {
    var src = await schemasFromReadingo(input, options);
    if (options && options.nativeSpacing) {
      src.warnings.push("若正文越往下偏差越大，可在 MD3 的「排版 → 正文」关闭「文字底部对齐」。这是全局设置，排版包不会改动它。");
    }
    return md3FromSchemas(src, options, src.warnings);
  }
  async function convertArchiveToReadingo(appearanceInput, layoutInput, options) {
    return convertArchiveViaSchemas(appearanceInput, layoutInput, options, true);
  }
  async function convertMd3ToReadingo(themeInput, layoutInput, options) {
    return convertMd3ViaSchemas(themeInput, layoutInput, options, true);
  }

  function reedenHighlightPalette(themeMode, schema, isNight) {
    themeMode = themeMode || {}; schema = schema || {};
    var primary = toArgb(schema.primaryColor || themeMode.primaryColor || themeMode.accentColor, 255, isNight ? "#FFF5F5F5" : "#FF315F4C");
    var text = toArgb(schema.textColor || themeMode.foregroundColor, 255, isNight ? "#FFADADAD" : "#FF303030");
    var bg = toArgb(schema.backgroundColor || themeMode.backgroundColor, 255, isNight ? "#FF000000" : "#FFF2F3F5");
    var secondary = toArgb(themeMode.mutedForegroundColor || schema.textColor || themeMode.foregroundColor, 255, isNight ? "#FF8C8C8E" : "#FF5E6863");
    var rawMuted = themeMode.mutedColor;
    var muted = toArgb(
      schema.mutedColor || themeMode.mutedForegroundColor || (rawMuted && Math.abs(brightness(rawMuted) - brightness(bg)) >= 25 ? rawMuted : null),
      255,
      isNight ? "#FF8C8C8E" : "#FF5E6863"
    );
    var accent = toArgb(themeMode.accentColor || schema.primaryColor || primary, 255, primary);
    return {
      primaryColor: primary, textColor: text, backgroundColor: bg,
      roleColor: primary, secondaryColor: secondary, mutedColor: muted, accentColor: accent
    };
  }
  function extractSchemaHighlightRules(schema) {
    if (!schema || !schema.boundHighlightRules) return [];
    var raw = parseNested(schema.boundHighlightRules), list = [];
    if (Array.isArray(raw)) {
      list = raw.map(function (entry, idx) {
        if (entry && entry.rule && typeof entry.rule === "object") return { id: entry.id || entry.rule.id || null, rule: entry.rule, order: idx, fromBound: true };
        if (entry && typeof entry === "object") return { id: entry.id || null, rule: entry, order: idx, fromBound: true };
        return null;
      }).filter(Boolean);
    } else if (typeof raw === "object") {
      list = Object.keys(raw).map(function (key, idx) {
        var entry = raw[key];
        if (entry && entry.rule && typeof entry.rule === "object") return { id: entry.id || key, rule: entry.rule, order: idx, fromBound: true };
        if (entry && typeof entry === "object") return { id: entry.id || key, rule: entry, order: idx, fromBound: true };
        return null;
      }).filter(Boolean);
    }
    // Bound rules may be disabled globally but are active within their schema.
    var ids = parseNested(schema.boundHighlightRuleIds);
    if (!Array.isArray(ids)) ids = [];
    if (ids.length) {
      var idRank = Object.create(null);
      ids.forEach(function (id, idx) { idRank[String(id)] = idx; });
      list.sort(function (a, b) {
        var ra = a.id != null && idRank[String(a.id)] != null ? idRank[String(a.id)] : 10000 + a.order;
        var rb = b.id != null && idRank[String(b.id)] != null ? idRank[String(b.id)] : 10000 + b.order;
        if (ra !== rb) return ra - rb;
        return number(a.rule.sortOrder, a.order) - number(b.rule.sortOrder, b.order);
      });
    } else {
      list.sort(function (a, b) { return number(a.rule.sortOrder, a.order) - number(b.rule.sortOrder, b.order); });
    }
    return list;
  }
  async function extractEmbeddedRed01HighlightRules(zip) {
    if (!zip || !zip.files) return [];
    var paths = Object.keys(zip.files).filter(function (path) { return !zip.files[path].dir && /\.red$/i.test(path); }).sort();
    var out = [];
    for (var i = 0; i < paths.length; i += 1) {
      try {
        var raw = await fileBytes(zip, paths[i]);
        if (!raw || raw.length < 6 || raw[0] !== 0x52 || raw[1] !== 0x45 || raw[2] !== 0x44 || raw[3] !== 0x01) continue;
        var unzipped = await gunzipBytes(raw.slice(4));
        if (!unzipped) continue;
        var parsed = JSON.parse(decoder.decode(unzipped));
        if (parsed && parsed.type === "highlightRule" && Array.isArray(parsed.data)) {
          parsed.data.forEach(function (item, idx) {
            var rule = item && (item.rule || item);
            if (rule && typeof rule === "object") out.push({id:item.id || rule.id || null,rule:rule,order:idx,fromBound:false});
          });
        }
      } catch (error) {}
    }
    return out;
  }
  // Android's ICU requires a bounded lookbehind. In multiline mode, being
  // N..M characters into the line is exactly "N characters behind" AND
  // "not M+1 characters behind". Two fixed-width tests also handle EOF
  // after the final line break, where the two engines disagree about ^.
  function androidRulePattern(pattern) {
    if (pattern.indexOf("(?<") < 0) return pattern;
    var flags = (/^(?:\(\?[imsu]+\))+/.exec(pattern) || [""])[0];
    if (/\(\?[imsu-]*[ms][imsu-]*[:)]/.test(pattern.slice(flags.length))) return pattern;
    var line = flags.indexOf("m") >= 0 && flags.indexOf("s") < 0;
    var out = "", inClass = false;
    for (var i=0; i<pattern.length; i++) {
      var c = pattern[i];
      if (c === "\\") {
        if (pattern[i+1] === "Q") {
          var end = pattern.indexOf("\\E",i+2);
          if (end < 0) return out + pattern.slice(i);
          out += pattern.slice(i,end+2);
          i = end+1;
        } else out += c + (pattern[++i] || "");
        continue;
      }
      if (c === "[") inClass = true;
      if (c === "]") inClass = false;
      if (inClass || c !== "(") { out += c; continue; }
      var m = /^\(\?<([=!])(\^?)(\.|\\[dDsSwW]|\[(?:\\.|[^\]\\])+\])(\+|\*|\{(\d+),(\d*)\})\)/.exec(pattern.slice(i));
      if (!m || (m[2] && (!line || m[3] !== "."))) { out += c; continue; }
      var low = m[4] === "+" ? 1 : Number(m[5] || 0);
      var high = m[6] ? Number(m[6]) : Infinity;
      if (high < low || low > 65535 || (high !== Infinity && high >= 65535)) { out += c; continue; }
      var negative = m[1] === "!";
      var tests = [];
      if (low) tests.push("(?<" + (negative ? "!" : "=") + m[3] + "{" + low + "})");
      if (m[2] && high !== Infinity) tests.push("(?<" + (negative ? "=" : "!") + m[3] + "{" + (high+1) + "})");
      out += !tests.length ? (negative ? "(?!)" : "(?:)") :
        negative && tests.length > 1 ? "(?:" + tests.join("|") + ")" : tests.join("");
      i += m[0].length-1;
    }
    return out;
  }
  // MD3 feeds Kotlin Regex.findAll one semantic chapter at a time. Only the
  // complete match is styled, so counting must not consume the other rows.
  // Android ICU requires a finite lookbehind. One unit is a *non-blank*
  // paragraph followed by all blank lines and indentation before the next.
  // Beyond these bounds the assertion fails closed instead of changing sides.
  function paragraphGate(side) {
    var blank = "\\s{0,512}", row = "\\S[^\\n]{0,7167}", next = row + "\\n" + blank;
    var start = "(?<=\\A" + blank + (side === "even" ? next : "") + "(?:" + next + next + "){0,511}";
    return {
      entire: "(?m)^(?![^\\S\\n]*(?:\\n|\\z))" + start + ")[^\\n]+",
      // A filter may end *before* the first printed character (indentation,
      // lazy or empty matches). Requiring a nonspace here makes the engine
      // extend a lazy match just to satisfy the assertion.
      tail: start + "(?:" + row + ")?)(?!(?<=^[^\\S\\n]{0,512})[^\\S\\n]*(?:\\n|\\z))",
      previousTail: start + row + ")"
    };
  }
  function md3ParagraphPattern(side, pattern) {
    if (side !== "odd" && side !== "even") return "";
    var gate = paragraphGate(side);
    var body = pattern.replace(/^(?:\(\?[imu]+\))+/, "");
    // A lazy quantifier without an end anchor can match just one character.
    if (/^\^?\.[+*](?:\??\$)?$/.test(body)) return gate.entire;
    // Inline filters must stay inside one paragraph. Restrict negated
    // classes and whitespace to that line. Leave explicit multi-line rules
    // for targets with an actual paragraph matcher.
    if (!body || /[\n\r]|\(\?[imsu-]*s|\\(?:[nRrAvZzXCQpP]|[xu]0*0[aAdD])/i.test(body.replace(/\\\\/g,""))) return "";
    var inside = false, expr = "";
    for (var i = 0; i < pattern.length; i++) {
      var ch = pattern[i];
      if (ch === "\\") {
        var key = pattern[++i];
        if (!key) return "";
        if (key === "s" || key === "D" || key === "W") {
          if (inside) return "";
          expr += "[^\\" + (key === "s" ? "S" : key.toLowerCase()) + "\\n]";
        } else expr += "\\" + key;
      } else if (ch === "[") {
        if (inside) return "";
        inside = true;
        if (pattern[i+1] === "^") { expr += "[^\\n"; i++; }
        else expr += ch;
      } else {
        if (ch === "]") inside = false;
        expr += ch;
      }
    }
    return inside ? "" : "(?m)(?:" + expr + ")" + gate.tail;
  }
  // Recognise only our complete encoding. A layout saved again by MD3 has
  // no Orange metadata, but colour and geometry edits must still win.
  function md3ParagraphSource(rule) {
    var raw = String(rule.pattern || "");
    if (Number(rule.targetScope) !== 2 || raw.indexOf("(?m)") !== 0 || raw.indexOf("(?<=\\A\\s{0,512}") < 0) return null;
    for (var side of ["odd","even"]) {
      var gate = paragraphGate(side);
      if (raw === gate.entire) return {parity:side, pattern:"^.+$", block:true};
      if (raw.startsWith("(?m)(?:")) {
        for (var tail of [gate.tail,gate.previousTail]) {
          if (raw.endsWith(")" + tail)) return {parity:side, pattern:raw.slice(7, -tail.length-1), block:false};
        }
      }
    }
    return null;
  }
  function normalizeReedenRuleMatch(rule) {
    if (!rule || typeof rule !== "object") return null;
    var ruleOptions = parseNested(rule.options);
    var hasHtml = typeof rule.replacement === "string" && Boolean(rule.replacement.trim());
    var side = String(ruleOptions && ruleOptions.match && ruleOptions.match.parity || "").toLowerCase();
    var alternating = !!side;
    var missing = false;
    var targetRaw = String(rule.target || "all").toLowerCase();
    var targetScope = 0;
    if (rule.titleOnly || targetRaw === "title" || targetRaw.indexOf("title") >= 0 || targetRaw.indexOf("标题") >= 0) targetScope = 1;
    else if (targetRaw === "body" || targetRaw === "content" || targetRaw === "text" || targetRaw.indexOf("正文") >= 0) targetScope = 2;
    var rawKeyword = String(rule.keyword || "").replace(/\r\n?/g, "\n");
    var pattern = "";
    if (!rawKeyword.trim()) {
      if (targetScope === 1) pattern = "(?m)^.+$";
      else if (side === "odd" || side === "even") pattern = "^.+$";
      else if (alternating || extractRawRuleBgBase64(rule, parseReedenCss(ruleStyle(rule)))) {
        pattern = "(?!)";
        missing = true;
      } else return null;
    } else if (rule.isRegex === false) {
      pattern = rawKeyword.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
    } else {
      pattern = rawKeyword;
      if (rule.isMultiline && !/^\(\?[isu]*m/.test(pattern)) pattern = "(?m)" + pattern;
      pattern = androidRulePattern(pattern);
    }
    if (rule.caseSensitive === false && !/^\(\?[msu]*i/.test(pattern)) pattern = "(?i)" + pattern;
    if (alternating && targetScope !== 1 && !missing) {
      var guarded = md3ParagraphPattern(side,pattern);
      if (guarded) { pattern = guarded; targetScope = 2; alternating = false; }
    }
    return { html:hasHtml, alternating:alternating, parity:side, missing:missing, targetScope:targetScope, pattern:pattern };
  }
  function extractSchemaTitleStyleRule(schema, existingEntries, nativeTitle) {
    var bts = schema && schema.boundTitleStyle;
    if (!bts || typeof bts !== "object") return null;
    var hasTitleRule = (existingEntries || []).some(function (entry) {
      var m = entry && entry.rule ? normalizeReedenRuleMatch(entry.rule) : null;
      return Boolean(m && !m.alternating && m.targetScope === 1);
    });
    if (hasTitleRule) return null;
    var containerRaw = String(bts.containerCss || "");
    var titleRaw = String(bts.titleCss || "");
    var containerDecls = splitCssDeclarations(containerRaw).filter(function (decl) {
      var colon = decl.indexOf(":");
      if (colon < 1) return false;
      var prop = decl.slice(0, colon).trim().toLowerCase();
      return /^(background|background-color|background-image|background-size|background-position|background-repeat|reeden-background-nine-slice|--reeden-background-nine-slice|reeden-background-nine-slice-scale|padding|padding-top|padding-right|padding-bottom|padding-left|border|border-bottom|border-radius)$/i.test(prop);
    });
    var titleDecls = splitCssDeclarations(titleRaw);
    var mergedCssText = containerDecls.concat(titleDecls).join("; ");
    if (!mergedCssText.trim()) return null;
    var mergedCss = parseReedenCss(mergedCssText);
    var bgImages = bts.backgroundImages && typeof bts.backgroundImages === "object" ? bts.backgroundImages : null;
    var matchedBgBase64 = "";
    if (bgImages && mergedCss["background-image"]) {
      var urlMatch = mergedCss["background-image"].match(/url\(\s*["']?([^"')]+)["']?\s*\)/i);
      if (urlMatch && typeof bgImages[urlMatch[1]] === "string" && bgImages[urlMatch[1]].length > 64) {
        matchedBgBase64 = bgImages[urlMatch[1]];
      }
    }
    var hasBgColor = Boolean(mergedCss["background-color"] || (mergedCss.background && !/url\(/i.test(mergedCss.background)));
    var hasUnderline = Boolean(mergedCss.__borderBottomStyle || (mergedCss["text-decoration-line"] || "").toLowerCase().indexOf("underline") >= 0);
    var rawColor = String(mergedCss.color || "").trim();
    var hasCustomColor = Boolean(rawColor && !/^\{textColor\}$/i.test(rawColor) && !/^(inherit|initial|unset|currentcolor|transparent)$/i.test(rawColor));
    if (!matchedBgBase64 && !hasBgColor && !hasUnderline && !hasCustomColor) return null;
    // A full MD3 layout already stores basic typography in the
    // native title. Standalone rule exports still need their own color.
    if (nativeTitle && hasCustomColor && !matchedBgBase64 && !hasBgColor && !hasUnderline &&
        titleDecls.every(function (decl) { return /^\s*(?:color|display|font-size|font-weight|line-height|letter-spacing|text-align)\s*:/i.test(decl); })) return null;
    var titleId = bts.id ? String(bts.id) : ("title-style-" + safeName(bts.name || "title"));
    return {
      id: titleId,
      order: -1,
      fromBound: true,
      fromTitleStyle: true,
      rule: {
        id: titleId,
        name: bts.name ? String(bts.name).trim() + "（标题样式）" : "章节标题样式",
        keyword: "",
        isRegex: false,
        titleOnly: true,
        target: "title",
        enabled: true,
        sortOrder: -10,
        styleCssText: mergedCssText,
        backgroundImageData: matchedBgBase64
      }
    };
  }
  function ruleStyle(rule) {
    if (String(rule.styleCssText || "").trim()) return rule.styleCssText;
    var colors = {red:"#F44336",orange:"#FF9800",yellow:"#FFEB3B",green:"#4CAF50",blue:"#2196F3",
      purple:"#9C27B0",pink:"#E91E63",brown:"#795548",grey:"#9E9E9E",gray:"#9E9E9E",accent:"{accentColor}"};
    var color = colors[String(rule.styleColorType || "").toLowerCase()] || "{primaryColor}";
    var type = String(rule.styleType || "").toLowerCase();
    if (type === "background") return "background-color: " + color;
    if (type === "halfbackground") return "background-color: " + color + "; reeden-background-height: half";
    if (type === "line-through" || type === "strikethrough") return "text-decoration: line-through " + color;
    if (type === "textcolor") return "color: " + color;
    if (/^(underline|solid|dashed|dotted|wavy|double)$/.test(type)) {
      return "text-decoration-line: underline; text-decoration-style: " + (type === "underline" ? "solid" : type) + "; text-decoration-color: " + color;
    }
    return "";
  }
  function extractRawRuleBgBase64(ruleObj, cssObj) {
    if (!ruleObj || typeof ruleObj !== "object") return "";
    var inline = String(cssObj && (cssObj["background-image"] || cssObj.background) || "").match(/url\(\s*["']?data:image\/(?:png|jpeg|gif|webp);base64,([A-Za-z0-9+/=\s]+)["']?\s*\)/i);
    if (inline) return inline[1].replace(/\s/g,"");
    if (typeof ruleObj.backgroundImageData === "string" && ruleObj.backgroundImageData.trim()) return ruleObj.backgroundImageData.trim().replace(/^data:image\/[^,]+;base64,/i, "");
    if (ruleObj.images && typeof ruleObj.images === "object") {
      var imgUrlMatch = ((cssObj && (cssObj["background-image"] || cssObj.background)) || "").match(/url\(\s*["']?([^"')]+)["']?\s*\)/i);
      var candKey = imgUrlMatch ? imgUrlMatch[1] : Object.keys(ruleObj.images)[0];
      var candVal = candKey ? ruleObj.images[candKey] : null;
      if (typeof candVal === "string" && candVal.length > 64) return candVal.trim();
    }
    return "";
  }
  // Bind a day/night pair only within the same file and matching scope.
  // A reordered night list must not let a fallback consume a later exact ID.
  function nightIds(entries, mode) {
    return mode === "dark" ? new Set(entries.map(function (e) { return e.id; }).filter(Boolean)) : null;
  }
  function nightRulePartner(entries, rule, reserved) {
    if (!entries) return null;
    var first = null;
    for (var i = 0; i < entries.length; i += 1) {
      var item = entries[i];
      if (!item.hasLight || item.darkRule || reserved.has(item.id)) continue;
      if (!first) first = item;
      if (rule.name && (item.rule || item.lightRule).name === rule.name) return item;
    }
    return first;
  }
  function duplicateEmbedded(entries, rule) {
    if (!entries || !entries.length) return false;
    var key = redRuleKey(rule,2);
    return entries.some(function (item) {
      var other = item.rule || item.lightRule;
      if (!item.fromBound && (other.enabled === false) !== (rule.enabled === false)) return false;
      return redRuleKey(other,2) === key || !!(item.darkRule && redRuleKey(item.darkRule,2) === key);
    });
  }
  function resolveRuleTextColor(ruleObj, cssObj, palette) {
    if (!palette) return null;
    if (cssObj && cssObj.__isGradientText === "1") {
      var gradColor = resolveReedenGradientColor(cssObj["background-image"] || cssObj.background, palette, true);
      if (gradColor) return gradColor;
    }
    var resolved = resolveReedenColor(cssObj && cssObj.color, palette);
    if (!resolved && ruleObj && String(ruleObj.styleType || "").toLowerCase() === "textcolor") resolved = palette.primaryColor;
    return resolved;
  }
  // Sample where the glyphs are painted, not the ornament or the page behind it.
  // A transparent centre must continue to follow the reader's day/night palette.
  async function framePaper(bytes, dims, slice, content) {
    var w = dims.width, h = dims.height;
    if (!slice || !(w && h) || w * h > 8000000) return null;
    var x = Math.round(slice.npLeft*w);
    var width = Math.max(1, w - x - Math.round(slice.npRight*w));
    var top = content ? content.npTop : 0, band = content ? 1-top-content.npBottom : 1;
    var bitmap;
    try {
      var y = Math.round((top + .25*band)*h), height = Math.max(1, Math.round(.5*band*h));
      var rgb = [];
      function sample(at) {
        for (var j=0;j<5;j++) for (var i=0;i<3;i++) {
          var pixel = at(Math.min(w-1, x + Math.floor((i+.5)*width/3)), Math.min(h-1, y + Math.floor((j+.5)*height/5)));
          if (pixel[3] >= 224) rgb.push(pixel);
        }
      }
      if (typeof createImageBitmap === "function" && typeof document !== "undefined") {
        bitmap = await createImageBitmap(new Blob([bytes], {type:imageMime(detectImageExtension(bytes, "bg.png"))}));
        var canvas = document.createElement("canvas");
        canvas.width=3; canvas.height=5;
        var ctx = canvas.getContext("2d", {willReadFrequently:true});
        ctx.imageSmoothingEnabled=false;
        var n=0;
        sample(function (sx,sy) {
          var dx=n%3, dy=Math.floor(n++/3);
          ctx.drawImage(bitmap,sx,sy,1,1,dx,dy,1,1);
          return ctx.getImageData(dx,dy,1,1).data;
        });
      } else {
        cropPngToRgbaInNode(bytes, null, sample);
      }
      if (rgb.length<12) return null;
      var levels = rgb.map(function(c){return inkLuminance(c[0],c[1],c[2]);}).sort(function(a,b){return a-b;});
      return levels[levels.length>>1];
    } catch (_) { return null; }
    finally { if (bitmap && bitmap.close) bitmap.close(); }
  }
  function inkLuminance(r,g,b) {
    function linear(v) { v /= 255; return v <= .04045 ? v/12.92 : Math.pow((v+.055)/1.055, 2.4); }
    return .2126*linear(r)+.7152*linear(g)+.0722*linear(b);
  }
  function isPaletteInk(css) {
    return /^\{(?:primary|text|secondary|muted|role|accent)Color\}$/i.test(unwrapCssVar(String(css.color || "").trim()));
  }
  function readableFrameInk(css, ink, other, paper) {
    if (paper == null || !isPaletteInk(css) || !ink || !other || ink === other) return ink;
    function contrast(color) {
      var value = parseInt(stripAlpha(color).slice(1),16);
      var level = inkLuminance(value>>16,value>>8&255,value&255);
      return (Math.max(level,paper)+.05)/(Math.min(level,paper)+.05);
    }
    return contrast(ink)<3 && contrast(other)>=4.5 && /^#FF/i.test(other) ? other : ink;
  }
  function reedenContentSlice(raw) {
    var parts = String(raw || "").trim().split(/\s*\/\s*/);
    if (parts.length !== 3) return null;
    var size = parts[1].split(/\s+/).map(Number), box = parts[2].split(/\s+/).map(Number);
    if (!(box[0] >= 0 && box[0] < box[2] && box[2] <= size[0] &&
          box[1] >= 0 && box[1] < box[3] && box[3] <= size[1])) return null;
    return {npLeft: box[0]/size[0], npTop: box[1]/size[1], npRight: (size[0]-box[2])/size[0], npBottom: (size[1]-box[3])/size[1]};
  }
  // Reeden's first box is the stretch rectangle. The optional third box
  // describes where the text may sit. MD3 scales all three rows uniformly
  // using the height of the middle band, but stretches only the centre column.
  function md3Decoration(ns, content, scale, height) {
    var rows = content || ns;
    var top = rows.npTop, bottom = rows.npBottom;
    if (height > 0) {
      var t = Math.round(height * top), b = Math.round(height * bottom);
      var maxEdges = height - Math.max(1, Math.round(height * .25));
      if (t + b > maxEdges) {
        t = Math.round(t * maxEdges / (t + b));
        b = maxEdges - t;
      }
      top = t / height;
      bottom = b / height;
    } else if (top + bottom > .75) {
      top *= .75 / (top + bottom);
      bottom = .75 - top;
    }
    var band = 1 - top - bottom;
    if (!content) scale *= band;
    return {np: Object.assign({}, ns, {npTop: top, npBottom: bottom}),
      scale: Math.max(.1, Math.min(5, Math.round(scale * 10000) / 10000))};
  }
  // Work on a bounded grid of premultiplied colours. Invisible RGB and small
  // paper grain are irrelevant, even on a dark page. Include an exact column
  // from the authored seam, which is often just one source pixel wide.
  async function inspectStretchColumns(bytes, dims, cols, content) {
    var w = dims.width, h = dims.height;
    if (!bytes || w * h > 8000000 || w < 3 || h < 2) return null;
    var n = Math.min(w,216), rows = Math.min(h,72);
    var mid = Math.floor((cols[0] + w - cols[1] - 1)/2);
    var start = content ? Math.round(w*content.npLeft) : 0;
    var end = content ? w-Math.round(w*content.npRight) : w;
    var outside = (mid < start || mid >= end) && (start > w*.55 || end < w*.45);
    if (outside) mid = Math.floor((start+end-1)/2);
    if (mid < 0 || mid >= w) return null;
    var grid = new Uint8ClampedArray((n+1)*rows*4), bitmap;
    try {
      if (typeof createImageBitmap === "function" && typeof document !== "undefined") {
        bitmap = await createImageBitmap(new Blob([bytes], {type:imageMime(detectImageExtension(bytes,"bg.png"))}));
        var canvas = document.createElement("canvas");
        canvas.width=n+1; canvas.height=rows;
        var ctx = canvas.getContext("2d", {willReadFrequently:true});
        ctx.imageSmoothingEnabled=false;
        ctx.drawImage(bitmap,0,0,n,rows);
        ctx.drawImage(bitmap,mid,0,1,h,n,0,1,rows);
        grid = ctx.getImageData(0,0,n+1,rows).data;
      } else if (!cropPngToRgbaInNode(bytes, null, function (at) {
        for (var y=0;y<rows;y++) for (var x=0;x<=n;x++) {
          grid.set(at(x===n ? mid : Math.floor((x+.5)*w/n),Math.floor((y+.5)*h/rows)),4*(y*(n+1)+x));
        }
        return true;
      })) return null;
    } catch (_) { return null; }
    finally { if (bitmap && bitmap.close) bitmap.close(); }
    function continuous(x, relaxed) {
      var sum = 0, changed = 0;
      for (var y=0;y<rows;y++) {
        var i=4*(y*(n+1)+x), j=i+4*(n-x);
        var a=grid[i+3], b=grid[j+3], delta=Math.abs(a-b);
        for (var c=0;c<3;c++) delta=Math.max(delta,Math.abs(grid[i+c]*a-grid[j+c]*b)/255);
        sum += delta;
        if (delta>46) changed += delta>120 ? 2 : 1;
      }
      return sum < rows * (relaxed ? 18 : 7) && changed < Math.max(2,rows*(relaxed ? .22 : .06));
    }
    var l = Math.floor(mid*n/w), r = l+1;
    if (outside) {
      // Side ornaments occasionally put the stretch line on the far side
      // of the artwork. Anchor them on their transparent text gap instead.
      for (var j=0;j<rows;j++) if (grid[4*(j*(n+1)+n)+3]>12) return null;
      if (!continuous(l)) return null;
    }
    while (l>0 && continuous(l-1)) l--;
    while (r<n && continuous(r)) r++;
    var minimum = [Math.ceil((l+.5)*w/n), Math.ceil((n-r+.5)*w/n)];
    while (l>0 && continuous(l-1,true)) l--;
    while (r<n && continuous(r,true)) r++;
    // Exports without a content box often place a sticker above or below a
    // flat writing surface. Require a continuous, wide patch of one colour
    // across multiple rows. Transparent gaps and illustrated rows do not vote.
    function writingBand() {
      if (content || w < h*1.45 || rows < 12) return null;
      function differs(i,j) {
        var a=grid[i+3], b=grid[j+3];
        if (Math.abs(a-b)>20) return true;
        for (var k=0;k<3;k++) if (Math.abs(grid[i+k]*a-grid[j+k]*b)>255*18) return true;
        return false;
      }
      var best=0, first=0, run=0, origin=-1;
      for (var y=0;y<rows;y++) {
        var xs=[], winner=-1;
        for (var x=0;x<13;x++) {
          var p=4*(y*(n+1)+Math.floor(n*(.2+.05*x)));
          if (grid[p+3]>=32) xs.push(p);
        }
        for (var a=0;a<xs.length && winner<0;a++) {
          var count=0;
          for (var b=0;b<xs.length;b++) if (!differs(xs[a],xs[b])) count++;
          if (count>=9) winner=xs[a];
        }
        if (winner<0) {run=0;continue;}
        if (!run || differs(origin,winner)) {run=0;origin=winner;}
        run++;
        if (run>best && y>=rows*.4 && y-run+1<=rows*.6) {best=run;first=y-run+1;}
      }
      var center=(first+best/2)/rows;
      return best>=rows*.32 && center>=.25 && center<=.75 ?
        {center:center, span:best/rows} : null;
    }
    return {surface:writingBand(), minimum:minimum, artwork:[Math.ceil((l+.5)*w/n), Math.ceil((n-r+.5)*w/n)],
      anchor:outside ? [mid,w-mid-1] : null};
  }
  async function md3InlineFrame(mapped, content, dims, textSize, padding, explicitScale, css, bytes) {
    var np = mapped.np, width = dims.width;
    var band = dims.height - Math.round(np.npTop * dims.height) - Math.round(np.npBottom * dims.height);
    var unit = estimatedTextHeight(textSize) / Math.max(1, band);
    var cols = [Math.round(np.npLeft*width), Math.round(np.npRight*width)];
    var edges = content ? [content.npLeft*width, content.npRight*width] : cols;
    // Two-rectangle exports omit the text box. For wide inline backgrounds
    // the authored horizontal padding is the only indication of where text
    // starts. Otherwise a one-pixel centre can make each cap several em wide.
    var hasTextEdges = !!content;
    if (!content && width > 2 * dims.height && np.npLeft > .1 && np.npRight > .1 &&
        !css.float && (!css.display || css.display === "inline")) {
      var left = parseCssLengthPx(css["padding-left"],textSize);
      var right = parseCssLengthPx(css["padding-right"],textSize);
      var natural = unit * mapped.scale;
      if (left > 0 && right > 0 && natural > 0 && left+right < natural*width) {
        edges = [Math.min(cols[0],left/natural),Math.min(cols[1],right/natural)];
        hasTextEdges = true;
      }
    }
    var page = [padding.left, padding.right];
    var guard = Math.max(1, textSize * .08);
    // Continuations start at the page margin in MD3. Balance the cap size
    // against a small amount of extra space rather than shrinking the ink
    // band until the text no longer fits its background.
    if (!explicitScale) {
      var fit = mapped.scale;
      var floor = .84 * (content ? 1 : band / dims.height);
      edges.forEach(function (edge, i) {
        if (edge <= 0) return;
        var available = Math.max(0, page[i] - guard);
        var limit = Math.max(available, textSize * 1.8);
        fit = Math.min(fit, Math.max(floor, available / (edge * unit)), limit / (edge * unit));
      });
      mapped.scale = Math.max(.1, Math.floor(fit * 10000) / 10000);
    }
    var ratio = mapped.scale * unit;
    // MD3 clamps each offset to half of the fragment width. A wrapped
    // closing quote can be only a quarter-em wide in proportional fonts.
    var halfGlyph = textSize * .1;
    function needsSpace(col, i) {
      // A small overhang is preferable to moving the authored seam.
      return col * ratio > Math.max(edges[i]*ratio, page[i]-guard) + textSize*.45 + guard*2;
    }
    var separate = content && (cols[0] > width-edges[1] || cols[1] > width-edges[0]);
    var skew = (parseCssLengthPx(css["padding-top"],textSize)||0)-(parseCssLengthPx(css["padding-bottom"],textSize)||0);
    var inferBand = !content && !explicitScale && width>dims.height*1.45 && Math.abs(skew)>textSize*.12 &&
      !css.float && (!css.display || css.display==="inline");
    var zone = inferBand || (hasTextEdges && (separate || cols.some(needsSpace))) ?
      await inspectStretchColumns(bytes, dims, cols, content) : null;
    var minHeight=.84;
    if (inferBand && zone && zone.surface) {
      var center=zone.surface.center;
      if (Math.abs(center-.5)>.055 && (center-.5)*skew>0) {
        // Shift both boundaries together so the bitmap's scale is stable.
        var top=Math.max(0,Math.min(dims.height-band,Math.round(center*dims.height-band/2)));
        np.npTop=top/dims.height;
        np.npBottom=(dims.height-band-top)/dims.height;
        if (hasTextEdges) {
          minHeight=Math.min(1.8,.86/zone.surface.span);
          mapped.scale=Math.max(mapped.scale,Math.ceil(minHeight*band/dims.height*10000)/10000);
          ratio=mapped.scale*unit;
        }
      }
    }
    if (zone && zone.anchor) {
      cols = zone.anchor;
      np.npLeft = cols[0]/width;
      np.npRight = cols[1]/width;
    }
    // Treat strong ornaments separately from paper grain. If a tall
    // margin would be required to keep a wide cap, reduce the image
    // uniformly first. A content box still needs to contain the glyphs.
    var adjusted = false;
    if (zone && hasTextEdges) {
      var minScale = content ? .84 : minHeight*band/dims.height;
      cols.forEach(function (col,i) {
        var protectedWidth = Math.min(col,zone.artwork[i]);
        var limit = Math.max(page[i]-guard, textSize*2.4) + halfGlyph;
        if (protectedWidth*ratio <= limit) return;
        var goal = Math.max(minScale,limit/(protectedWidth*unit));
        if (goal < mapped.scale) {
          mapped.scale = Math.max(.1, Math.floor(goal*10000)/10000);
          ratio = mapped.scale*unit;
          if (explicitScale) adjusted = true;
        }
      });
    }
    var offsets = [], advances = [], insets = [];
    cols.forEach(function (col, i) {
      var edge = edges[i] * ratio;
      // Translate intact caps with negative offsets whenever possible.
      // Keep the source seam unless a narrow tail would force an
      // excessive inset. Only borrow columns in the text region.
      if (hasTextEdges && needsSpace(col,i)) {
        var inside = Math.max(Math.ceil(edges[i]), Math.floor((edge+halfGlyph)/ratio));
        var available = Math.max(page[i]-guard, textSize*1.8, edge);
        var safe = zone ? Math.min(zone.minimum[i], Math.floor((available + halfGlyph)/ratio)) : 0;
        if (zone) {
          var artLimit = Math.floor((Math.max(available,textSize*2.65)+halfGlyph)/ratio);
          safe = Math.max(safe, Math.min(zone.artwork[i],artLimit));
          if (Math.min(zone.artwork[i],col)>artLimit) adjusted = true;
        }
        col = Math.min(col, Math.max(inside,safe));
        np[i ? "npRight" : "npLeft"] = col / width;
      }
      var extent = Math.max(edge, col * ratio - halfGlyph);
      offsets.push(preciseLayoutValue(edge - col * ratio, 0));
      advances.push(extent > 0 ? Math.ceil(extent + textSize * .16) : 0);
      insets.push(extent > 0 ? Math.ceil(extent + guard) : 0);
    });
    // Line padding is added outside the text box in MD3. Reserve just the
    // visible overhang plus breathing room. A Reeden CSS padding value can
    // include the height of the artwork which has already been scaled here.
    var vertical = [np.npTop,np.npBottom].map(function(frac) {
      return Math.max(0,Math.round(frac*dims.height)*ratio+estimatedTextHeight(textSize)*(mapped.scale-1)/2);
    });
    return {advance:advances,offset:offsets,insets:insets,vertical:vertical,adjusted:adjusted};
  }
  function reserveFrameInsets(cfg, metadata, warnings) {
    var changed = false;
    ["paddingLeft", "paddingRight"].forEach(function (key, side) {
      var current = number(cfg[key], 20);
      var required = metadata.reduce(function (n, item) {
        return item && item.frameInsets ? Math.max(n, item.frameInsets[side]) : n;
      }, current);
      if (required > current) {
        cfg[key] = required;
        changed = true;
      }
    });
    if (changed) warnings.push("已为跨行高亮留出边距，左 " + cfg.paddingLeft + " dp，右 " + cfg.paddingRight + " dp。");
  }
  // Readingo exports its keyword list separately from the appearance ZIP.
  // Copy only transferable fields. Local typeface and image paths, and
  // private annotations, never belong in the converted theme.
  function readingoKeyword(r, skipped) {
    if (!r || typeof r.keyword !== "string" || r.styleMode || r.styleCssText || r.styleType ||
        !(Number.isInteger(r.fgColor) || Number.isInteger(r.bgColor))) return r;
    function color(val, flag) {
      return flag !== false && Number.isInteger(val) && val >= -2147483648 && val <= 4294967295 ?
        signedIntToCssColor(val) : null;
    }
    var fg=color(r.fgColor,r.textColorEnabled), bg=color(r.bgColor,r.backgroundColorEnabled);
    var css=[];
    if (fg) css.push("color:"+fg);
    if (bg) css.push("background-color:"+bg);
    if (r.independentParagraph === true) css.push("display:block");
    if (r.fontEnabled && r.fontFamily) skipped.add("本机字体");
    if (r.cardBackground) skipped.add("本机卡片底图");
    if (r.lineStyle) skipped.add("独立线条样式");
    return { name:r.keyword.slice(0,48), keyword:r.keyword, target:r.bodyOnly === true ? "body" : "all",
      enabled:r.enabled !== false && css.length > 0, isRegex:r.isRegex === true, caseSensitive:true,
      styleMode:"advanced",styleCssText:css.join(";") };
  }
  // Standalone Reeden rule files use RED 01 + gzip, unlike RED 04 theme ZIPs.
  async function readStandaloneRules(bytes, warnings) {
    if (hasHeader(bytes, [82,69,68,1])) {
      bytes = await gunzipBytes(bytes.slice(4));
      if (!bytes) throw new Error("无法解压 RED 高亮规则。");
    }
    var value;
    try { value = JSON.parse(decoder.decode(bytes)); }
    catch (_) { throw new Error("无法识别，请选择 Reeden 高亮规则或主题。"); }
    if (value && value.type === "highlightRule") value = value.data;
    else if (value && value.type == null && Array.isArray(value.data)) value = value.data;
    else if (value && (Array.isArray(value.highlightRules) || Array.isArray(value.rules))) value=value.highlightRules || value.rules;
    else if (value && value.boundHighlightRules) value = parseNested(value.boundHighlightRules);
    var list = Array.isArray(value) ? value : [value];
    var entries = [], skipped = new Set();
    list.forEach(function (item, i) {
      var r = readingoKeyword(item && (item.rule || item), skipped);
      if (!r || typeof r !== "object" || (typeof r.keyword !== "string" && !r.titleOnly && r.target !== "title") ||
          (!normalizeReedenRuleMatch(r))) {
        warnings.push("第 " + (i+1) + " 条缺少有效的 Reeden 匹配条件，已跳过。");
        return;
      }
      entries.push({rule:r, order:i, fromBound:false});
    });
    if (skipped.size) warnings.push("Readingo 关键词已保留可用文字和底色，未导入"+Array.from(skipped).join("、")+"。");
    return entries;
  }
  // Import the source marks directly. Wrapping them as an embedded RED
  // theme would merge siblings sharing a keyword and bind inactive rules.
  async function standaloneRuleTemplate(bytes) {
    var warnings = [];
    var entries = await readStandaloneRules(bytes,warnings);
    if (!entries.length) throw new Error(warnings[0] || "没有可导入的高亮规则。");
    var spec = {config:defaultHighlightLayout(),zip:new JSZip()};
    return buildArchiveTemplateFromMd3({manifest:{}},spec,"高亮规则",warnings,
      {ruleImport:true, selectedMarks:entries, nativeSpacing:true});
  }

  function namedMd3Rules(items, group, layout) {
    return items.map(function (item, i) {
      var rule = Object.assign({}, item.rule);
      rule.name = "【" + group + "】" + rule.name;
      rule.configName = layout ? JSON.stringify([layout]) : null;
      rule.position = i;
      var hash = md5Hex(encoder.encode(JSON.stringify([group,layout,item.key])));
      rule.id = [hash.slice(0,8),hash.slice(8,12),"3"+hash.slice(13,16),"8"+hash.slice(17,20),hash.slice(20)].join("-");
      return rule;
    });
  }
  function inlineFallbackNotice(count) {
    return "MD3 已将 " + count + " 条整段高亮从 block 降为 inline。换行后外框逐行绘制，头像等装饰可能重复。";
  }
  function exportMd3HighlightGroup(items, options) {
    var group = safeName(options && options.groupName, "高亮规则").slice(0, 64);
    var layout = String(options && options.layoutName || "").trim();
    var rules = namedMd3Rules(items,group,layout);
    var count = items.filter(function (item) { return item.inlineFallback; }).length;
    return {rules:rules, warnings:count ? [inlineFallbackNotice(count)] : [],
      files:rules.length ? [{name:group+".json", mime:"application/json",
      bytes:encoder.encode(JSON.stringify(rules,null,2))}] : []};
  }

  function md3RuleConfigNameList(rule) {
    var names = parseNested(rule && rule.configName);
    return Array.isArray(names) ? names : null;
  }
  function md3RuleIsActiveForLayout(rule, layoutName) {
    var names = md3RuleConfigNameList(rule);
    return !(layoutName && Array.isArray(names) && names.length && names.indexOf(layoutName) < 0);
  }
  function md3RebindConfigName(rule, oldLayoutName, newLayoutName) {
    var names = md3RuleConfigNameList(rule);
    if (!Array.isArray(names) || !names.length || !oldLayoutName || oldLayoutName === newLayoutName) return rule.configName;
    if (names.indexOf(oldLayoutName) < 0) return rule.configName;
    return JSON.stringify(names.map(function (value) { return value === oldLayoutName ? newLayoutName : value; }));
  }
  function md3RuleDedupeSignature(rule, imageHash) {
    var stable = {};
    Object.keys(rule || {}).sort().forEach(function (key) {
      if (key === "id" || key === "position" || key === "configName" || key === "name" ||
          key === "bgImage" || key === "sampleText") return;
      if (rule[key] !== undefined) stable[key] = rule[key];
    });
    return JSON.stringify([stable, rule && rule.bgImage ? ("image:" + (imageHash || "missing")) : ""]);
  }
  async function md3RuleImageHash(zip, rule) {
    if (!rule || !rule.bgImage) return "";
    var path = resolveLayoutAsset(zip, rule.bgImage);
    if (!path) return "";
    try { return md5Hex(await zip.file(path).async("uint8array")).toLowerCase(); }
    catch (_) { return ""; }
  }
  function defaultHighlightLayout() {
    return augmentMd3ReadConfig({bgAlpha:100,bgType:0,bgTypeNight:0,bgStr:"#FFFFFF",bgStrNight:"#181818",
        textColor:"#303030",textColorNight:"#CCCCCC",textSize:17,titleSize:21,titleSizeRelative:false,
        lineSpacingExtra:15,paragraphSpacing:2,titleLineSpacingExtra:15,titleLineSpacingSub:15,
        titleTopSpacing:6,titleBottomSpacing:14,titleMode:0,letterSpacing:0,
        paddingTop:12,paddingBottom:12,paddingLeft:20,paddingRight:20,
        headerMode:2,footerMode:1,paragraphIndent:"　　"});
  }
  async function exportArchiveHighlightZip(items, options) {
    if (!items.length) throw new Error("请先选择高亮规则。");
    options = options || {};
    var name = safeName(options.groupName,"高亮规则").slice(0,64);
    var layout = options.layoutZip ? await parseLayout(options.layoutZip) :
      {config:defaultHighlightLayout(),zip:new JSZip()};
    if (options.layoutZip && (!layout || !isMd3LayoutConfig(layout.config))) throw new Error("请选择 MD3 的排版 ZIP。");
    var selected = items.map(function (item, i) {
      var src = item.templateSource;
      if (!src) throw new Error("请重新导入源高亮文件。");
      var enabled = src.enabled || (options.enableSelected && src.canEnable);
      return {id:"selected-" + i, rule:Object.assign({},src.rule,{enabled:!!enabled}),
        mode:src.mode, darkRule:src.darkRule, image:item.image && item.image.bytes};
    });
    var warnings = [];
    var out = await buildArchiveTemplateFromMd3({manifest:{}},layout,name,warnings,
      {nativeSpacing:true,selectedMarks:selected,groupName:name});
    return {name:name + " Archive 阅读模板.zip",bytes:out.bytes,mime:"application/zip",warnings:warnings};
  }
  async function exportMd3HighlightZip(items, options) {
    if (!items.length) throw new Error("请先选择高亮规则。");
    var name = safeName(options && options.groupName, "高亮规则").slice(0,64);
    var base = options && options.layoutZip;
    var zip = new JSZip(), cfg, comment = "";
    var configPath = "readConfig.json";
    var oldLayoutName = "";
    if (base) {
      var parsed = await parseLayout(base);
      zip = parsed.zip;
      cfg = parsed.config;
      configPath = findByBasename(zip, "readConfig.json") || configPath;
      if (!zip.file(configPath) || !isMd3LayoutConfig(cfg) ||
          (cfg.highlightRules != null && !Array.isArray(cfg.highlightRules))) {
        throw new Error("请选择 MD3 的排版 ZIP，不能使用应用主题或 Archive 排版。");
      }
      comment = zip.file(configPath).comment;
      oldLayoutName = String(cfg.name || "").trim();
      if (cfg.name === name) name += " · 高亮";
    } else {
      cfg = defaultHighlightLayout();
    }
    var rules = namedMd3Rules(items,name,name);
    // Paused presets do not alter the layout unless the user explicitly
    // activates them for this copy. Never turn on an incomplete expression.
    var activeItems = [];
    rules.forEach(function (rule, idx) {
      var item = items[idx];
      if (options && options.enableSelected === true && item.canEnable && rule.pattern) rule.enabled = true;
      if (rule.enabled) activeItems.push(item);
    });
    var usedIds = new Set(), seenActive = new Map(), existingRules = [];
    var originals = await sourceMarkIndex(zip), snapshots = [];
    // Older Orange layouts may still have detached backups that occupy an ID.
    originals.forEach(function (mark, id) {
      if (mark && mark.detached) usedIds.add(id);
    });
    var oldRules = Array.isArray(cfg.highlightRules) ? cfg.highlightRules : [];
    var existingImageByHash = new Map(), imageHashCache = new Map(), globalOldCount = 0;
    for (var pi = 0; pi < oldRules.length; pi += 1) {
      var prev = oldRules[pi];
      if (!prev || typeof prev !== "object" || !prev.bgImage) continue;
      var prevPath = resolveLayoutAsset(zip, prev.bgImage);
      if (!prevPath || prevPath.indexOf("/") >= 0) continue;
      if (!imageHashCache.has(prevPath)) {
        try { imageHashCache.set(prevPath, md5Hex(await zip.file(prevPath).async("uint8array")).toLowerCase()); }
        catch (_) { imageHashCache.set(prevPath, ""); }
      }
      var prevHash = imageHashCache.get(prevPath);
      if (prevHash && !existingImageByHash.has(prevHash)) existingImageByHash.set(prevHash, prevPath);
    }
    for (var oi = 0; oi < oldRules.length; oi += 1) {
      var old = oldRules[oi];
      if (!old || typeof old !== "object") continue;
      var copy = Object.assign({}, old);
      copy.configName = md3RebindConfigName(old, oldLayoutName, name);
      var oldId = typeof copy.id === "string" && copy.id.trim() ? copy.id.trim() : "";
      if (!oldId || usedIds.has(oldId)) {
        do { oldId = makeId(); } while (usedIds.has(oldId));
      }
      copy.id = oldId;
      usedIds.add(oldId);
      copy.position = existingRules.length;
      existingRules.push(copy);
      var oldNames = md3RuleConfigNameList(copy);
      if (oldNames === null || oldNames.length === 0) globalOldCount += 1;
      if (md3RuleIsActiveForLayout(copy, name)) {
        var origin = originals.get(oldId);
        var oldHash = await md3RuleImageHash(zip, copy);
        var oldSig = md3RuleDedupeSignature(copy, oldHash);
        if (origin && origin.key && origin.stamp === originalRuleStamp(copy,oldHash)) oldSig += ":" + origin.key;
        seenActive.set(oldSig, (seenActive.get(oldSig) || 0) + 1);
      }
    }
    var added = new Map(), duplicates = [], warnings = [], inlineCount = 0;
    for (var ni = 0; ni < rules.length; ni += 1) {
      var rule = rules[ni], item = items[ni];

      if (item && item.image) {
        rule.bgImage = item.image.filename;
        rule.manualNineSlice = item.manualNineSlice;
      }
      var itemImageHash = item && item.image ? md5Hex(item.image.bytes).toLowerCase() : "";
      var newSig = md3RuleDedupeSignature(rule, itemImageHash);
      if (item.key && seenActive.has(newSig + ":" + item.key)) newSig += ":" + item.key;
      // Match the existing layout one-to-one. Two differently named source
      // variants can share MD3's single-colour fallback. They are still
      // separate presets. Identical inputs were deduplicated at inspection.
      var copies = seenActive.get(newSig) || 0;
      if (copies > 0) {
        seenActive.set(newSig, copies - 1);
        duplicates.push(rule.name);
        continue;
      }
      if (usedIds.has(rule.id)) {
        do { rule.id = makeId(); } while (usedIds.has(rule.id) || rules.some(function (other) { return other !== rule && other.id === rule.id; }));
      }
      usedIds.add(rule.id);
      if (item && item.image) {
        var original = item.image.filename, file = added.get(original);
        if (!file) {
          var reused = existingImageByHash.get(itemImageHash);
          if (reused) {
            file = reused;
          } else {
            file = original;
            var index = 1;
            while (zip.file(file)) file = "highlight_rule_bg_" + (index++) + "_" + original;
            zip.file(file,item.image.bytes);
          }
          added.set(original,file);
        }
        rule.bgImage = file;
      }
      rule.position = existingRules.length;
      existingRules.push(rule);
      if (item.inlineFallback) inlineCount++;
      if (item.templateSource) snapshots.push({rule:rule, key:item.key, source:item.templateSource,
        canEnable:item.canEnable, imageHash:itemImageHash});
    }
    cfg.name = name;
    cfg.highlightRules = existingRules;
    reserveFrameInsets(cfg, activeItems, warnings);
    var wantsCenter = activeItems.some(function (it) { return Boolean(it && it.centerTitleNineSlice); });
    var wantsClamp = activeItems.some(function (it) { return Boolean(it && (it.clampTitleTop || it.centerTitleNineSlice)); });
    var needCenter = wantsCenter && number(cfg.titleMode, 0) !== 1;
    var needClamp = wantsClamp && number(cfg.titleTopSpacing, 0) < 0;
    if (needCenter || needClamp) {
      if (!options || options.syncTitleAlignment !== false) {
        if (needCenter) { cfg.titleMode = 1; warnings.push("已按标题九宫格高亮将章节标题设为居中。"); }
        if (needClamp) { cfg.titleTopSpacing = 0; warnings.push("已将负的章节标题上边距修正为 0。"); }
      } else {
        var changes = [];
        if (needCenter) changes.push("将章节标题设为居中");
        if (needClamp) changes.push("将负的章节标题上边距修正为 0");
        warnings.push("标题九宫格高亮与当前排版不一致（完整转换会" + changes.join("并") +
          "）；已保留底稿排版，未同步标题对齐。");
      }
    }
    if (inlineCount) warnings.unshift(inlineFallbackNotice(inlineCount));
    if (duplicates.length) warnings.push("已跳过 " + duplicates.length + " 条与底稿重复的规则。");
    if (globalOldCount) warnings.push("底稿含 " + globalOldCount + " 条全局规则（未绑定排版），已按原样保留 configName=null，导入后仍会对所有排版生效。");
    await storeSourceMarks(zip,snapshots,originals,warnings);
    zip.file(configPath,jsonText(cfg),{comment:comment});
    return {name:name+" MD3 排版.zip",mime:"application/zip",bytes:await generateThemeZip(zip),
      skipped:duplicates.length,duplicates:duplicates,warnings:warnings};
  }

  function isMd3LayoutConfig(cfg) {
    return !!cfg && (typeof cfg.titleSizeRelative === "boolean" ||
      (typeof cfg.titleSize === "number" && Array.isArray(cfg.highlightRules) && cfg.titleSizeDiff == null));
  }
  async function convertReedenHighlightBatch(inputs, options) {
    var warnings = [], items = [], seen = new Set(), sources = [];
    for (var i=0; i<inputs.length; i++) {
      var input = inputs[i], name = input.name || ("文件 " + (i+1)), notes = [];
      var start = items.length, duplicates = 0, archiveNotes = [];
      try {
        var bytes = await inputBytes(typeof input.arrayBuffer === "function" ? input : input.bytes || input);
        if (isPrivateReedenBytes(bytes)) throw new Error("加密主题不可转换。");
        var parsed, size = 17;
        if (isReedenBytes(bytes)) {
          parsed = await loadReeden(bytes);
          var mode = await loadReedenReaderMode(parsed,false) || await loadReedenReaderMode(parsed,true);
          if (mode && mode.layout) size = reedenSize(mode.layout);
        } else {
          parsed = {theme:{}, standaloneRules:await readStandaloneRules(bytes,notes)};
        }
        if (options && options.targetLayout) {
          var target = options.targetLayout;
          size = number(target.textSize, size);
          if (parsed.standaloneRules) {
            parsed.standalonePalette = function (night) {
              var suffix = night ? "Night" : "";
              return reedenHighlightPalette({}, {textColor:target["textColor"+suffix],
                primaryColor:target["textAccentColor"+suffix],
                backgroundColor:target["bgType"+suffix] === 0 ? target["bgStr"+suffix] : null},night);
            };
          }
        }
        archiveNotes = notes.slice();
        var result = await convertReedenHighlightRulesToMd3(parsed, name, size, notes, {
          nativeSpacing:true, retainTemplateSource:true, deferInlineNotice:true, targetLayout:options && options.targetLayout
        });
        result.rules.forEach(function (rule,ruleIndex) {
          var image = result.images.find(function (asset) { return asset.filename === rule.bgImage; });
          var clean = Object.assign({},rule);
          delete clean.id; delete clean.position; delete clean.configName;
          delete clean.bgImage; delete clean.fontPath;
          var meta = result.titleMeta && result.titleMeta[ruleIndex] || {};
          if (image) {
            clean.manualNineSlice = false;
          } else if (rule.bgImage) {
            clean.manualNineSlice = false;
            notes.push("「"+rule.name+"」的背景图未能提取，仅保留文字等属性。");
          }
          var asset = image && {filename:"highlight_rule_bg_"+md5Hex(image.bytes).toLowerCase()+"."+image.filename.split(".").pop(), bytes:image.bytes};
          var original = meta.source;
          var key = md5Hex(encoder.encode(JSON.stringify([clean,asset && asset.filename,rule.manualNineSlice,
            !!meta.center,!!meta.clampTop,!!meta.canEnable,original && redRuleKey(original.rule,2),original && original.mode,
            original && original.darkRule && redRuleKey(original.darkRule,2)])));
          if (seen.has(key)) { duplicates++; return; }
          seen.add(key);
          items.push({rule:clean,key:key,source:name,sourceIndex:i,ruleIndex:ruleIndex,hasImage:!!asset,image:asset,manualNineSlice:rule.manualNineSlice,
            inlineFallback:!!meta.inlineFallback, frameInsets:meta.frameInsets || meta.pausedInsets, canEnable:meta.canEnable,
            centerTitleNineSlice:!!meta.center,clampTitleTop:!!meta.clampTop});
          // Keep source CSS and artwork out of selection payloads and MD3 JSON.
          if (original) Object.defineProperty(items[items.length-1],"templateSource",{value:original});
        });
        if (duplicates) {
          archiveNotes.push("已合并 "+duplicates+" 条重复规则。");
          notes.push(archiveNotes[archiveNotes.length-1]);
        }
        if (!result.rules.length) notes.push("没有可导出的 MD3 高亮规则。");
      } catch (e) { notes.push(e.message || "读取失败"); }
      notes = notes.filter(function (note) { return !note.startsWith("已将 Reeden 内嵌的"); });
      sources.push({name:name,duplicates:duplicates,count:items.length-start,warnings:notes,archiveWarnings:items.length>start ? archiveNotes : notes});
      notes.forEach(function (note) { warnings.push(name+" · "+note); });
    }
    if (!(options && options.targetLayout) && items.some(function (item) { return item.image; })) {
      warnings.push("JSON 和 TXT 无法携带配图与九宫格。如需保留，请导出含图排版 ZIP。");
    }
    var preview = exportMd3HighlightGroup(items,options);
    return Object.assign(preview,{items:items,sources:sources,warnings:preview.warnings.concat(warnings)});
  }

  async function convertReedenHighlightRulesToMd3(parsed, md3LayoutName, baseTextSize, warnings, options) {
    warnings = Array.isArray(warnings) ? warnings : [];
    var baseSize = Math.max(8, number(baseTextSize, 17));
    var lightMode = await loadReedenReaderMode(parsed, false);
    var darkMode = await loadReedenReaderMode(parsed, true);
    var theme = parsed && parsed.theme || {};
    var lightPalette = reedenHighlightPalette(theme.light, lightMode && lightMode.schema, false);
    var darkPalette = reedenHighlightPalette(theme.dark, darkMode && darkMode.schema, true);
    var defaultPalette = lightMode && lightMode.schema ? lightPalette : darkPalette;
    var primarySourceLayout = (lightMode && lightMode.layout) || (darkMode && darkMode.layout) || {};
    var highlightSidePadding = (function () {
      var layout = options && options.targetLayout && typeof options.targetLayout === "object" ? options.targetLayout : primarySourceLayout;
      return {
        left: Math.max(0, number(layout.paddingLeft, 20)),
        right: Math.max(0, number(layout.paddingRight, 20))
      };
    })();
    var highlightTitleSize = Math.max(8, baseSize + number(
      primarySourceLayout.txtTitleFontSizeDiff != null ? primarySourceLayout.txtTitleFontSizeDiff : primarySourceLayout.titleFontSizeDiff, 0));
    if (options && options.targetLayout && typeof options.targetLayout === "object" &&
        (options.targetLayout.titleSize != null || typeof options.targetLayout.titleSizeRelative === "boolean")) {
      highlightTitleSize = Math.max(8, md3AbsoluteTitleSize(options.targetLayout));
    }
    var collected = [];
    var seenById = Object.create(null);
    var seenByScopePattern = Object.create(null);
    var noteFlags = { html: false, alternating:false, customFont: false, stroke: false, gradient: false, gradientText: false, nightBgDiff: false, imgDecodeFail: false };
    function addEntries(entries, modeKind) {
      var reserved = nightIds(entries,modeKind);
      entries.forEach(function (entry) {
        var r = entry && entry.rule;
        if (!r || typeof r !== "object") return;
        var matchInfo = normalizeReedenRuleMatch(r);
        if (!matchInfo) return;
        var idKey = entry.id ? "id:" + entry.id : null;
        var match = parseNested(r.options);
        var spKey = JSON.stringify([matchInfo.targetScope,matchInfo.pattern,r.matchAcrossParagraphs !== false,
          match && match.match && match.match.scope || "",match && match.match && match.match.parity || "",r.replacement || ""]);
        var peers = seenByScopePattern[spKey];
        if (modeKind === "embedded" && duplicateEmbedded(peers,r)) return;
        var existing = idKey ? seenById[idKey] : null;
        if (existing && (existing.signature !== spKey || modeKind === "embedded" ||
            (modeKind === "light" && redRuleKey(existing.rule,2) !== redRuleKey(r,2)) ||
            (modeKind === "dark" && existing.darkRule))) {
          existing = null;
          entry = Object.assign({}, entry, {id:makeId()});
          idKey = "id:" + entry.id;
          warnings.push("高亮标识重复但内容不同，已分别保留。");
        }
        if (!existing && reserved) existing = nightRulePartner(peers,r,reserved);
        if (!existing) {
          var sigKey = idKey || ("sig:" + String(r.name || "") + "\0" + spKey);
          existing = {
            key: sigKey, signature:spKey, id: entry.id, rule: r, darkRule: null,
            matchInfo: matchInfo, fromBound: entry.fromBound, fromTitleStyle: Boolean(entry.fromTitleStyle),
            lightPalette: null, darkPalette: null, hasLight: false, order: collected.length
          };
          if (idKey) seenById[idKey] = existing;
          if (!seenByScopePattern[spKey]) seenByScopePattern[spKey] = [];
          seenByScopePattern[spKey].push(existing);
          collected.push(existing);
        }
        if (modeKind === "light") {
          existing.lightPalette = lightPalette;
          existing.hasLight = true;
        } else if (modeKind === "dark") {
          existing.darkPalette = darkPalette;
          if (existing.hasLight && existing.rule !== r) existing.darkRule = r;
        } else {
          existing.lightPalette = existing.lightPalette || defaultPalette;
        }
      });
    }
    if (lightMode && lightMode.schema) {
      var lightEntries = extractSchemaHighlightRules(lightMode.schema);
      var lightTitleEntry = extractSchemaTitleStyleRule(lightMode.schema, lightEntries, options && options.nativeTitle);
      if (lightTitleEntry) lightEntries = lightEntries.concat([lightTitleEntry]);
      addEntries(lightEntries, "light");
    }
    if (darkMode && darkMode.schema) {
      var darkEntries = extractSchemaHighlightRules(darkMode.schema);
      var darkTitleEntry = extractSchemaTitleStyleRule(darkMode.schema, darkEntries, options && options.nativeTitle);
      if (darkTitleEntry) darkEntries = darkEntries.concat([darkTitleEntry]);
      addEntries(darkEntries, "dark");
    }
    if (parsed.standaloneRules) {
      if (parsed.standalonePalette) {
        lightPalette = parsed.standalonePalette(false);
        darkPalette = parsed.standalonePalette(true);
      } else if (parsed.standaloneRules.some(function(e){return /\{[A-Za-z]/.test(ruleStyle(e.rule));})) {
        warnings.push("独立规则引用主题颜色，暂用默认日夜配色。可选择 MD3 排版作为配色来源。");
      }
      addEntries(parsed.standaloneRules, "light");
      collected.forEach(function (item) { item.darkPalette = darkPalette; });
    }
    var embeddedRed01 = await extractEmbeddedRed01HighlightRules(parsed && parsed.zip);
    if (embeddedRed01.length) addEntries(embeddedRed01, "embedded");
    var layoutKey = options && options.nativeTitle && !options.targetLayout && parsed.zip && parsed.zip.file(ruleSheetPath) ?
      markLayoutKey(theme,lightMode,darkMode) : null;
    await restoreMarkDetails(parsed && parsed.zip, collected, addEntries, warnings, layoutKey);

    var md3Rules = [];
    var images = [];
    var titleMeta = [];
    var imageByMd5 = Object.create(null);
    var configNameJson = jsonText([safeName(md3LayoutName || (theme.name) || "Reeden 转换主题")]);

    for (var i = 0; i < collected.length; i += 1) {
      var item = collected[i];
      var rule = item.rule;
      var ruleName = String(rule.name || ("高亮规则 " + (md3Rules.length + 1))).trim() || ("高亮规则 " + (md3Rules.length + 1));
      var targetScope = item.matchInfo.targetScope;
      if (item.matchInfo.missing) warnings.push("「" + ruleName + "」没有匹配词，已保留并停用，请先填写匹配词。");
      var pattern = item.matchInfo.pattern;

      var css = parseReedenCss(ruleStyle(rule));
      var darkCss = item.darkRule ? parseReedenCss(ruleStyle(item.darkRule)) : css;
      var source = options && options.retainTemplateSource && (!item.md3 || !options.nativeTitle) ? {
        rule:rule, darkRule:item.darkRule, mode:lightMode && darkMode && item.fromBound ?
          (!item.hasLight ? "dark" : !item.darkRule ? "light" : "") : "",
        enabled: !item.matchInfo.missing && (item.fromBound || rule.enabled !== false),
        canEnable: !item.matchInfo.missing
      } : null;
      // Only adapt the MD3 view of the CSS. Archive and round trips use
      // the untouched source, including the paragraph box and night skin.
      var inlineFallback = !item.md3 && targetScope !== 1 &&
        (/^block$/i.test(css.display) || /^block$/i.test(darkCss.display));
      if (inlineFallback) {
        if (/^block$/i.test(css.display)) css.display = "inline";
        if (/^block$/i.test(darkCss.display)) darkCss.display = "inline";
        noteFlags.blocks = (noteFlags.blocks || 0) + 1;
      }
      if (item.matchInfo.html) noteFlags.html = true;
      if (item.matchInfo.alternating) noteFlags.alternating = true;
      else if (item.matchInfo.parity) noteFlags.paragraphSides = true;
      if (css["font-family"] && /reeden-font:/i.test(css["font-family"]) && !/reeden-font:_system/i.test(css["font-family"])) noteFlags.customFont = true;
      if (css["-webkit-text-stroke-width"] || css["-webkit-text-stroke-color"]) noteFlags.stroke = true;

      var dayPal = item.lightPalette || item.darkPalette || defaultPalette;
      var nightPal = item.darkPalette || (item.darkRule && darkPalette);

      var bgImageFilename = null;
      var bgImageFit = ({ contain: 1, cover: 2 })[String(css["background-size"] || "").toLowerCase()] || 0;
      var manualNineSlice = false;
      var np = { npTop: 0.1, npRight: 0.1, npBottom: 0.1, npLeft: 0.1 };
      var bgImageScale = 1, inlineFrame = null, paragraphFrame = false;
      var titleBannerFrame = null;

      var rawBgBase64 = extractRawRuleBgBase64(rule, css);
      if (item.darkRule) {
        var darkBgBase64 = extractRawRuleBgBase64(item.darkRule, darkCss);
        if (darkBgBase64 !== rawBgBase64 && (darkBgBase64 || rawBgBase64)) noteFlags.nightBgDiff = true;
      }
      if (rawBgBase64) {
        var compressedBytes = decodeBase64Safe(rawBgBase64);
        var imgBytes = compressedBytes ? await gunzipBytes(compressedBytes) : null;
        if (imgBytes && imgBytes.length > 16) {
          var ext = detectImageExtension(imgBytes, "bg.png");
          if (ext === "img") ext = "png";
          var hash = md5Hex(imgBytes);
          if (imageByMd5[hash]) {
            bgImageFilename = imageByMd5[hash];
          } else {
            bgImageFilename = "highlight_rule_bg_" + md3Rules.length + "_bg_" + hash.slice(0, 8).toLowerCase() + "." + ext;
            imageByMd5[hash] = bgImageFilename;
            images.push({ filename: bgImageFilename, bytes: imgBytes });
          }
          var dims = imageDimensions(imgBytes, ext, 0);
          var rawNineSlice = css["reeden-background-nine-slice"] || css["--reeden-background-nine-slice"];
          var isVarNineSlice = !css["reeden-background-nine-slice"] && Boolean(css["--reeden-background-nine-slice"]);
          var parsedNs = parseReedenNineSlice(rawNineSlice, dims.width, dims.height, isVarNineSlice);
          // A block title with percentage side padding and a width-only
          // background illustration (for example buildings sitting in the
          // left padding) is CSS-sized to the title container. MD3 has no
          // container-relative background width, so map the illustration to a
          // manual nine-slice whose left band equals that padding and whose
          // advance shifts both the artwork and title text right together.
          if (!parsedNs && targetScope === 1 && dims.width > 0 && dims.height > 0) {
            var bannerSize = String(css["background-size"] || "").trim().toLowerCase();
            var bannerWidthMatch = bannerSize.match(/^([\d.]+)%\s+auto$/);
            var bannerRepeat = String(css["background-repeat"] || "repeat").trim().toLowerCase();
            var bannerPosition = String(css["background-position"] || "").trim().toLowerCase();
            var bannerAlign = String(css["text-align"] || "left").trim().toLowerCase();
            var bannerDisplay = String(css.display || "").toLowerCase();
            var bannerPadLeftMatch = String(css["padding-left"] || "").trim().match(/^([\d.]+)%$/);
            var bannerPadRight = parseCssLengthPx(css["padding-right"], baseSize);
            var bannerLeftAnchored = !bannerPosition || /^left(?:\s|$)/.test(bannerPosition) || /^0(?:%|px)?(?:\s|$)/.test(bannerPosition);
            var bannerBlock = /\bblock\b/.test(bannerDisplay);
            var bannerAlignLeft = !bannerAlign || bannerAlign === "left" || bannerAlign === "start";
            var bannerRightZero = bannerPadRight == null || bannerPadRight === 0;
            if (bannerBlock && bannerRepeat === "no-repeat" && bannerWidthMatch && bannerLeftAnchored &&
                bannerAlignLeft && bannerPadLeftMatch && bannerRightZero) {
              var bannerPadLeftPct = Number(bannerPadLeftMatch[1]);
              var bannerWidthPct = Number(bannerWidthMatch[1]);
              if (bannerPadLeftPct > 0 && bannerPadLeftPct < 100 && Number.isFinite(bannerWidthPct) && bannerWidthPct > 0) {
                var bannerLeft = bannerPadLeftPct / 100;
                var bannerLineDp = estimatedTextHeight(highlightTitleSize) || 1;
                // 384dp matches the 720px / 300dpi reference device; the
                // artwork only occupies the left padding so small viewport
                // width differences never cover title text.
                var bannerBlockWidthDp = Math.max(120, 384 - highlightSidePadding.left - highlightSidePadding.right);
                var bannerDisplayWidthDp = bannerBlockWidthDp * Math.max(0.01, Math.min(2, bannerWidthPct / 100));
                var bannerScale = bannerDisplayWidthDp * dims.height / (bannerLineDp * dims.width);
                bgImageScale = Math.round(Math.max(0.1, Math.min(5, bannerScale)) * 10000) / 10000;
                bgImageFit = 3;
                manualNineSlice = true;
                np = { npTop: 0, npRight: 0, npBottom: 0, npLeft: Math.round(bannerLeft * 1000000) / 1000000 };
                var bannerFrameWidthDp = bgImageScale * bannerLineDp * dims.width / dims.height;
                var bannerMarginLeft = Math.max(0, parseCssLengthPx(css["margin-left"], baseSize) || 0);
                titleBannerFrame = {
                  letterSpacingBefore: preciseLayoutValue(bannerLeft * bannerFrameWidthDp + bannerMarginLeft, 0),
                  letterSpacingAfter: 0
                };
              }
            }
          }
          if (parsedNs) {
            bgImageFit = 3;
            manualNineSlice = true;
            np = parsedNs;
            var rawNsScale = String(css["reeden-background-nine-slice-scale"] || css["--reeden-background-nine-slice-scale"] || "").trim();
            var scaleMatch = rawNsScale.match(/^([\d.]+)\s*(%)?$/);
            var padTopPx = parseCssLengthPx(css["padding-top"], baseSize) || 0;
            var padBottomPx = parseCssLengthPx(css["padding-bottom"], baseSize) || 0;
            var vPad = Math.max(0, padTopPx) + Math.max(0, padBottomPx);
            if (scaleMatch) {
              var rawScaleNum = Number(scaleMatch[1]);
              var scaleFactor = scaleMatch[2] ? rawScaleNum / 100 : rawScaleNum;
              if (Number.isFinite(scaleFactor) && scaleFactor > 0) {
                bgImageScale = Math.round(Math.max(0.1, Math.min(5, scaleFactor)) * 100) / 100;
              }
            } else {
              if (vPad > 0) bgImageScale = Math.round(Math.min(2.5, Math.max(1, 1 + vPad / (baseSize * 1.8))) * 100) / 100;
            }
            if (css["--md3-center-scale"] != null) {
              bgImageScale = Math.max(0.1, Math.min(5, number(css["--md3-center-scale"], bgImageScale)));
            } else {
              var contentBox = reedenContentSlice(rawNineSlice);
              if (contentBox && !scaleMatch) {
                var basis = css["reeden-background-nine-slice-basis"] || css["--reeden-background-nine-slice-basis"];
                bgImageScale = targetScope === 1 && basis === "bubble" ? Math.min(1.5, 1 + vPad / (6 * baseSize)) : 1;
              }
              var mapped = md3Decoration(parsedNs, contentBox, bgImageScale, dims.height);
              if (targetScope !== 1 && dims.width && dims.height) {
                paragraphFrame = !!contentBox && !css.float && !!item.matchInfo.parity &&
                  pattern === paragraphGate(item.matchInfo.parity).entire;
                if (paragraphFrame && !scaleMatch) {
                  // MD3 draws one frame per line. Scale the whole card's ink
                  // band, then reserve the real cap extents on wrapped lines.
                  var band = 1 - mapped.np.npTop - mapped.np.npBottom;
                  var line = estimatedTextHeight(baseSize);
                  var desired = Math.min(2.25, band * (1 + vPad / line));
                  var edge = Math.max(contentBox.npLeft,contentBox.npRight);
                  if (edge > 0) desired = Math.min(desired, 2.2 * baseSize * band * dims.height / (edge * dims.width * line));
                  mapped.scale = preciseLayoutValue(Math.max(1,desired),1);
                }
                inlineFrame = await md3InlineFrame(mapped, contentBox, dims, baseSize, highlightSidePadding,
                  !!scaleMatch || paragraphFrame, css,imgBytes);
                if (inlineFrame.adjusted) noteFlags.frameFit = true;
              }
              np = mapped.np;
              bgImageScale = mapped.scale;
              // A tall illustration above a title has an empty lower half.
              // Stretching the central pixel horizontally smears the artwork.
              // Reserve the illustrated half, scale its full width as one unit.
              if (options && options.nativeSpacing && targetScope===1 && !contentBox && !scaleMatch &&
                  dims.width>=dims.height && dims.height>0 && padTopPx>=2*baseSize && padTopPx>=2*padBottomPx &&
                  Math.abs(np.npLeft-.5)<.04 && Math.abs(parsedNs.npTop-.5)<.04 &&
                  !parseCssLengthPx(css["padding-left"],baseSize) && !parseCssLengthPx(css["padding-right"],baseSize)) {
                np={npLeft:0,npRight:0,npTop:.51,npBottom:.18};
                bgImageScale=Math.min(1.35,Math.max(.85,(padTopPx+padBottomPx)*.31/estimatedTextHeight(baseSize)));
              }
            }
          }
        } else {
          noteFlags.imgDecodeFail = true;
        }
      }

      var textColorHex = resolveRuleTextColor(rule, css, dayPal);
      var textColorNightHex = nightPal ? resolveRuleTextColor(item.darkRule || rule, darkCss, nightPal) : null;
      if (manualNineSlice && bgImageFilename && textColorHex && textColorNightHex &&
          textColorHex !== textColorNightHex && (isPaletteInk(css) || isPaletteInk(darkCss))) {
        var paper = await framePaper(imgBytes, dims, parsedNs, reedenContentSlice(rawNineSlice));
        var dayInk = readableFrameInk(css, textColorHex, textColorNightHex, paper);
        var nightInk = readableFrameInk(darkCss, textColorNightHex, textColorHex, paper);
        if (dayInk !== textColorHex || nightInk !== textColorNightHex) {
          noteFlags.frameInk = true;
          textColorHex = dayInk;
          textColorNightHex = nightInk;
        }
      }

      var bgColorHex = null;
      if (css.__isGradientText === "1") {
        noteFlags.gradientText = true;
        if (!bgImageFilename) bgColorHex = resolveReedenColor(css["background-color"], dayPal);
      } else {
        if (css.__hasGradient === "1") noteFlags.gradient = true;
        if (!bgImageFilename) {
          bgColorHex = resolveReedenColor(css["background-color"] || css.background || css["background-image"], dayPal);
        }
      }

      var underlineMode = 0, underlineWidth = 1, underlineColorHex = null;
      var decoLine = String(css["text-decoration-line"] || "").toLowerCase();
      var styleTypeLower = String(rule.styleType || "").toLowerCase();
      var half = isHalfMark(css) && !!bgColorHex && !bgImageFilename;
      if (half) {
        // A native half-highlight owns the lower half of each text run.
        // Do not paint the same colour a second time behind the whole run.
        underlineMode = 7;
        underlineColorHex = bgColorHex;
        bgColorHex = null;
        if (css.__borderBottomStyle || /underline|line-through/.test(decoLine)) noteFlags.extraLine = true;
      } else if (/underline|line-through/.test(decoLine)) {
        var decoStyle = String(css["text-decoration-style"] || "solid").toLowerCase();
        underlineMode = /line-through/.test(decoLine) ? 6 : md3StrokeStyle(decoStyle);
        underlineColorHex = resolveReedenColor(css["text-decoration-color"], dayPal);
        var thickPx = parseCssLengthPx(css["text-decoration-thickness"], baseSize);
        if (thickPx != null && thickPx > 0) underlineWidth = Math.min(8, preciseLayoutValue(thickPx, 1));
      } else if (css.__borderBottomStyle) {
        underlineMode = md3StrokeStyle(css.__borderBottomStyle);
        underlineColorHex = resolveReedenColor(css.__borderBottomColor || css.color, dayPal);
        var bbPx = parseCssLengthPx(css.__borderBottomWidth, baseSize);
        if (bbPx != null && bbPx > 0) underlineWidth = Math.min(8, preciseLayoutValue(bbPx, 1));
      } else if (decoLine !== "none" && /^(underline|solid|dashed|dotted|wavy|double|strikethrough|line-through)$/.test(styleTypeLower)) {
        underlineMode = md3StrokeStyle(styleTypeLower);
        underlineColorHex = resolveReedenColor(css["text-decoration-color"] || css.color, dayPal) || dayPal.primaryColor;
      }

      var rawWeight = String(css["font-weight"] || "").toLowerCase();
      var reedenBold = Number(css["reeden-font-bold"]);
      var numWeight = Number(rawWeight);
      var fontWeight = Number.isFinite(reedenBold) && reedenBold >= 3 ? readerWeight(reedenBold * 100 + 200, 700)
        : (rawWeight === "bold" || rawWeight === "bolder" ? 700 : readerWeight(numWeight, 400));
      var isItalic = /^(italic|oblique)$/i.test(css["font-style"] || "");

      var fontSizeOffset = 0;
      if (css["font-size"]) {
        var fsRaw = String(css["font-size"]).trim();
        var fsEm = fsRaw.match(/^([\d.]+)\s*(?:em|rem)$/i);
        var fsPct = fsRaw.match(/^([\d.]+)\s*%$/i);
        var fsPx = fsRaw.match(/^([\d.]+)\s*(?:px|sp|dp)?$/i);
        if (fsEm) fontSizeOffset = Math.round((Number(fsEm[1]) - 1) * baseSize);
        else if (fsPct) fontSizeOffset = Math.round((Number(fsPct[1]) / 100 - 1) * baseSize);
        else if (fsPx) fontSizeOffset = Math.round(Number(fsPx[1]) - baseSize);
        fontSizeOffset = Math.max(-8, Math.min(16, fontSizeOffset));
      }

      var md3Rule = {
        bgImageFit: bgImageFit,
        bgImageScale: bgImageScale,
        configName: configNameJson,
        enabled: !item.matchInfo.missing && !item.matchInfo.alternating && (item.fromBound || rule.enabled !== false),
        fontSizeOffset: fontSizeOffset,
        fontWeight: fontWeight,
        id: String(item.id || rule.id || makeId()),
        isItalic: isItalic,
        manualNineSlice: manualNineSlice,
        name: ruleName,
        npBottom: np.npBottom,
        npLeft: np.npLeft,
        npRight: np.npRight,
        npTop: np.npTop,
        pattern: pattern,
        position: md3Rules.length,
        sampleText: targetScope === 1 ? "第一章 雨夜来客" : (/[“”「」『』"]/.test(pattern) ? "她轻声说：“今晚就出发。”" : "她轻声说：今晚就出发。"),
        targetScope: targetScope,
        underlineMode: underlineMode,
        underlineOffset: css["text-underline-offset"] != null ? parseCssLengthPx(css["text-underline-offset"], baseSize) : 2,
        underlineWidth: underlineWidth
      };
      Object.keys(highlightLengths).forEach(function (key) {
        var prop = highlightLengths[key];
        var override = ({letterSpacingBefore:"--md3-advance-left",letterSpacingAfter:"--md3-advance-right",
          bgLengthOffsetLeft:"--md3-offset-left",bgLengthOffsetRight:"--md3-offset-right"})[key];
        var value = override && css[override] != null ? css[override] : css[prop];
        md3Rule[key] = preciseLayoutValue(parseCssLengthPx(value, baseSize), 0);
      });
      // Native Reeden padding advances the text cursor. Only exported MD3
      // CSS distinguishes decorative overhang from the actual advance.
      ["Left", "Right"].forEach(function (side) {
        if (css["--md3-advance-" + side.toLowerCase()] != null) return;
        var key = "letterSpacing" + (side === "Left" ? "Before" : "After");
        var offset = "bgLengthOffset" + side;
        md3Rule[key] = preciseLayoutValue(md3Rule[key] + md3Rule[offset], 0);
        // Solid fills need both the painted extension and the full text
        // advance. Image frames already account for their own edge geometry.
        if (bgImageFilename || !bgColorHex || md3Rule[offset] < 0) md3Rule[offset] = 0;
        if (inlineFrame) {
          var index = side === "Left" ? 0 : 1;
          // A block's padding is space *inside* the original fixed-width
          // picture. Copying it again as a glyph advance can lose a line.
          var advance = paragraphFrame || inlineFallback ? Math.min(baseSize * .65, md3Rule[key]) : md3Rule[key];
          md3Rule[key] = Math.max(advance, inlineFrame.advance[index]);
          md3Rule[offset] = inlineFrame.offset[index];
        }
        if (targetScope === 1 && manualNineSlice && css["text-align"] === "center" && !String(rule.keyword || "").trim()) {
          md3Rule[key] = Math.max(0, parseCssLengthPx(css["padding-" + side.toLowerCase()], baseSize) || 0);
        }
      });
      if (inlineFrame && !css.float && (paragraphFrame || !css.display || css.display === "inline")) {
        ["Top","Bottom"].forEach(function (side,i) {
          var key="lineSpacing"+side, overhang=inlineFrame.vertical[i];
          var space=Math.max(Math.max(0,overhang-baseSize*.12),Math.min(md3Rule[key],overhang+baseSize*.18));
          md3Rule[key]=preciseLayoutValue(space,0);
        });
      }
      if (options && options.nativeSpacing) {
        // MD3 shares a rule store across layouts. Reimporting one layout must
        // not rebind rules already used by a different theme.
        var hashId = md5Hex(encoder.encode(JSON.stringify([md3LayoutName, targetScope, md3Rule.position, pattern])));
        md3Rule.id = [hashId.slice(0,8),hashId.slice(8,12),"3"+hashId.slice(13,16),"8"+hashId.slice(17,20),hashId.slice(20)].join("-");
      }
      if (titleBannerFrame) {
        md3Rule.letterSpacingBefore = titleBannerFrame.letterSpacingBefore;
        md3Rule.letterSpacingAfter = titleBannerFrame.letterSpacingAfter;
        md3Rule.bgLengthOffsetLeft = 0;
        md3Rule.bgLengthOffsetRight = 0;
      }
      if (bgImageFilename) md3Rule.bgImage = bgImageFilename;
      function setRuleColors(key, day, night) {
        if (day) md3Rule[key] = colorToSignedInt(day);
        if (night && night !== day) md3Rule[key + "Night"] = colorToSignedInt(night);
      }
      setRuleColors("textColor", textColorHex, textColorNightHex);
      var nightBackground = darkCss["background-color"] || (darkCss.__isGradientText !== "1" && (darkCss.background || darkCss["background-image"]));
      setRuleColors("underlineColor", underlineColorHex, nightPal && resolveReedenColor(half ? nightBackground :
        darkCss["text-decoration-color"] || darkCss.__borderBottomColor || (underlineColorHex && darkCss.color), nightPal));
      if (underlineMode === 5) md3Rule.underlineSvgPath = dotPath;
      if (!bgImageFilename) {
        if (!half) setRuleColors("bgColor", bgColorHex, nightPal && resolveReedenColor(nightBackground, nightPal));
        setRuleColors("borderColor", resolveReedenColor(css["border-color"], dayPal), nightPal && resolveReedenColor(darkCss["border-color"], nightPal));
        var radiusPx = parseCssLengthPx(css["border-radius"], baseSize);
        var borderPx = parseCssLengthPx(css["border-width"], baseSize);
        md3Rule.borderRadius = Math.max(0, Math.min(64, preciseLayoutValue(radiusPx, 0)));
        md3Rule.borderWidth = Math.max(0, Math.min(16, preciseLayoutValue(borderPx, 0)));
      }
      if (item.md3 || item.originalLayout) {
        if (item.originalLayout) {
          // A colour originally inherited from the page has no numeric field.
          // Do not bake the current fallback colour into that slot.
          ["textColor","bgColor","borderColor","underlineColor"].forEach(function (key) {
            delete md3Rule[key];
            delete md3Rule[key+"Night"];
          });
        }
        Object.assign(md3Rule, item.md3 || item.originalLayout);
        if (md3Rule.underlineMode !== 5) delete md3Rule.underlineSvgPath;
        inlineFrame = null;
      }
      md3Rules.push(md3Rule);
      var titleNineSlice = Boolean(css["reeden-background-nine-slice"]);
      var blankTitle = targetScope === 1 && !String(rule.keyword || "").trim() && !item.fromTitleStyle;
      var archiveTitleSize = Math.max(8, roundedLayoutValue(baseSize, 17));
      titleMeta.push({
        source:source, inlineFallback:inlineFallback,
        frameInsets: inlineFrame && md3Rule.enabled ? inlineFrame.insets : null,
        pausedInsets: inlineFrame && !md3Rule.enabled ? inlineFrame.insets : null,
        canEnable: !item.matchInfo.alternating && !item.matchInfo.missing && pattern !== "(?!)",
        center: blankTitle && titleNineSlice && css["text-align"] === "center",
        clampTop: blankTitle && titleNineSlice && !!(options && options.nativeSpacing) &&
          parseCssLengthPx(css["padding-top"], archiveTitleSize) >= archiveTitleSize * 2
      });
    }

    if (md3Rules.length) warnings.push("已将 Reeden 内嵌的 " + md3Rules.length + " 条高亮规则转换为 MD3 高亮规则。");
    if (noteFlags.blocks && !(options && options.deferInlineNotice)) warnings.unshift(inlineFallbackNotice(noteFlags.blocks));
    if (noteFlags.html) warnings.push("MD3 保留匹配条件和静态样式，显示书籍原文，不执行 HTML 替换。");
    if (noteFlags.paragraphSides) warnings.push("已按每章非空正文段落区分奇偶。MD3 用正则计数，长章耗时较多。每章最多 1,024 段，单段超过 7,168 字或连续空白超过 512 字时，后续高亮可能停止。");
    if (noteFlags.alternating) warnings.push("部分奇偶规则包含跨段条件、标题或不支持的设置，已保留并停用，避免误匹配。");
    if (noteFlags.customFont) warnings.push("Reeden 高亮规则引用的本机专属字体（reeden-font）未打包在 .red 内，MD3 将沿用当前正文/应用字体。");
    if (noteFlags.extraLine) warnings.push("MD3 同一段文字只支持一种线条效果，半高底色与下划线并存时优先保留半高底色。");
    if (noteFlags.stroke) warnings.push("Reeden 高亮文字描边（-webkit-text-stroke）在 MD3 中无对应属性，已忽略。");
    if (noteFlags.gradientText) warnings.push("Reeden 高亮渐变文字（background-clip: text）在 MD3 中已提取主色转为纯色文字。");
    if (noteFlags.gradient) warnings.push("Reeden 高亮渐变背景在 MD3 中已降级为纯色背景。");
    if (lightMode && darkMode && collected.some(function (r) { return r.fromBound && (!r.hasLight || !r.darkRule); })) {
      warnings.push("MD3 日夜共用高亮匹配规则，只在一个模式启用的规则可能在另一模式也会出现。");
    }
    if (noteFlags.nightBgDiff) warnings.push("部分 Reeden 高亮规则为日/夜间分别配置了背景图；MD3 单条高亮仅支持一套背景图与独立夜间文字色（textColorNight），已保留日间背景图并合并夜间文字色。");
    if (noteFlags.imgDecodeFail) warnings.push("部分 Reeden 高亮规则背景图解压失败，已降级为无图高亮规则。");
    if (noteFlags.frameInk) warnings.push("部分气泡的自动字色与底图过于接近，已沿用另一模式的同款字色。");
    if (noteFlags.frameFit) warnings.push("部分行内插画过宽，已优先保留边饰并适配窄行，缩放或拉伸范围可能与原图略有不同。");
    return { rules: md3Rules, images: images, titleMeta: titleMeta };
  }
  function activeMd3Rules(config, includePaused) {
    var disabledCount = 0, items = [];
    var name = String(config.name || "").trim();
    var rules = Array.isArray(config.highlightRules) ? config.highlightRules : [];
    rules.forEach(function (rule, index) {
      if (!rule || typeof rule !== "object") return;
      var names = parseNested(rule.configName);
      if (name && Array.isArray(names) && names.length && names.indexOf(name) < 0) return;
      if (rule.enabled === false) {
        disabledCount += 1;
        if (!includePaused) return;
      }
      items.push({ hr:rule, idx:index });
    });
    items.sort(function (a, b) { return number(a.hr.position, a.idx) - number(b.hr.position, b.idx); });
    return { items: items, disabledCount: disabledCount };
  }
  function md3RuleColor(rule, key, night) {
    return signedIntToCssColor(night && rule[key + "Night"] != null ? rule[key + "Night"] : rule[key]);
  }
  var highlightLengths = {
    bgLengthOffsetLeft: "padding-left", bgLengthOffsetRight: "padding-right",
    letterSpacingBefore: "margin-left", letterSpacingAfter: "margin-right",
    lineSpacingTop: "padding-top", lineSpacingBottom: "padding-bottom"
  };
  // HighlightRule and the reader's built-in page underline use different
  // enums. MD3 draws mode 5 in a 100-unit coordinate system, baseline y=50.
  var dotPath = Array.from({length:25},function(_,i) { return "M" + (i*4+1.5) + " 50h1"; }).join(" ");
  function strokePath(value) {
    return typeof value === "string" && value.length <= 24576 &&
      /^\s*[mM][-+.,\s\dEeMmZzLlHhVvCcSsQqTtAa]+$/.test(value) ? value : "";
  }
  function md3StrokeStyle(kind) {
    return ({solid:1, underline:1, dashed:2, wavy:3, double:4, dotted:5, "line-through":6, strikethrough:6})[kind] || 1;
  }
  function isHalfMark(css) {
    return /^half$/i.test(css["reeden-background-height"] || css["--reeden-background-height"] || "");
  }
  function halfMarkFill(color) {
    return "linear-gradient(to bottom, transparent 50%, " + color + " 50%)";
  }
  function markSvgBackground(r, night) {
    var path = strokePath(r.underlineSvgPath);
    if (!path || Number(r.underlineMode) !== 5 || path === dotPath) return "";
    var color = md3RuleColor(r, "underlineColor", night) || md3RuleColor(r,"textColor",night) || (night ? "#eee" : "#222");
    // Constrain SVG to path commands and converted colours. No imported
    // markup or external references. WebView clones this layer per line.
    var width = Math.max(.25,Math.min(20,number(r.underlineWidth,1)));
    var offset = Math.min(10,Math.max(-12,number(r.underlineOffset,2)));
    var svg = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 34 100 32" preserveAspectRatio="none">' +
      '<path d="' + path + '" fill="none" stroke="' + color + '" stroke-width="' + (2*width) + '"/></svg>';
    return 'url("data:image/svg+xml;base64,' + bytesToBase64(encoder.encode(svg)) + '") 50% calc(100% + ' +
      (8+offset) + 'px) / 100% 16px no-repeat';
  }
  function md3RuleCss(rule, night, hasImage, baseSize, keepAdvance, forTemplate) {
    var decls = [];
    var text = md3RuleColor(rule, "textColor", night);
    if (text) decls.push("color: " + text);
    if (!hasImage) {
      var bg = md3RuleColor(rule, "bgColor", night);
      var border = md3RuleColor(rule, "borderColor", night);
      if (bg) decls.push("background-color: " + bg);
      if (rule.borderRadius > 0) decls.push("border-radius: " + preciseLayoutValue(rule.borderRadius, 0) + "px");
      if (rule.borderWidth > 0 && (border || bg)) {
        decls.push("border-style: solid", "border-width: " + preciseLayoutValue(rule.borderWidth, 0) + "px", "border-color: " + (border || bg));
      }
    }
    var weight = readerWeight(rule.fontWeight, 400);
    if (weight !== 400) decls.push("font-weight: " + weight);
    if (rule.isItalic) decls.push("font-style: italic");
    var offset = number(rule.fontSizeOffset, 0);
    if (offset) decls.push("font-size: " + Math.max(0.5, Math.min(3, 1 + offset / baseSize)).toFixed(4) + "em");
    var stroke = Number(rule.underlineMode);
    if (stroke === 7) {
      var marker = md3RuleColor(rule,"underlineColor",night) || text || "currentColor";
      if (hasImage || bg) decls.push("box-shadow: inset 0 -.58em 0 " + marker);
      else if (forTemplate) decls.push("background-image: " + halfMarkFill(marker));
      else decls.push("background-color: " + marker, "reeden-background-height: half");
    } else if (stroke > 0) {
      var style = ({1:"solid",2:"dashed",3:"wavy",4:"double",5:rule.underlineSvgPath === dotPath ? "dotted" : "solid"})[stroke] || "solid";
      var underline = md3RuleColor(rule, "underlineColor", night);
      decls.push("text-decoration-line: " + (stroke === 6 ? "line-through" : "underline"), "text-decoration-style: " + style);
      if (underline) decls.push("text-decoration-color: " + underline);
      if (rule.underlineWidth > 0) decls.push("text-decoration-thickness: " + preciseLayoutValue(rule.underlineWidth, 1) + "px");
      if (rule.underlineOffset != null) decls.push("text-underline-offset: " + preciseLayoutValue(rule.underlineOffset, 2) + "px");
    }
    Object.keys(highlightLengths).forEach(function (key) {
      var px = preciseLayoutValue(rule[key], 0);
      // Compensate inline padding so extending a background does not
      // change the advance of the next glyph.
      if (key === "letterSpacingBefore" || key === "letterSpacingAfter") {
        var side = key === "letterSpacingBefore" ? "Left" : "Right";
        var signed = preciseLayoutValue(rule["bgLengthOffset" + side], 0);
        if (keepAdvance && signed) {
          decls.push("--md3-advance-" + side.toLowerCase() + ": " + px + "px");
          // CSS padding cannot represent negative offsets. Keep the value
          // separate from the margin that positions the next character.
          if (signed < 0) decls.push("--md3-offset-" + side.toLowerCase() + ": " + signed + "px");
        }
        if (signed > 0) px = preciseLayoutValue(px - signed, 0);
      }
      if (px > 0 || (px < 0 && key.indexOf("letterSpacing") === 0)) decls.push(highlightLengths[key] + ": " + px + "px");
    });
    return decls;
  }
  // Resolve rule pictures once per file. Night variants, when present, may
  // use the same basename with different pixels and nine-patch dimensions.
  function ruleArtwork(parsed, warnings, transform) {
    var byFile = new Map();
    async function get(ref) {
      if (!ref || !parsed || !parsed.zip) return null;
      var path = resolveLayoutAsset(parsed.zip, ref, parsed.configPath);
      if (!path) { warnMissingLayoutAsset(warnings, false); return null; }
      if (byFile.has(path)) return byFile.get(path);
      var bytes = await fileBytes(parsed.zip, path);
      if (!bytes || !bytes.length) return null;
      var svg = /^\s*(?:<\?xml[\s\S]{0,120})?<svg[\s>]/i.test(decoder.decode(bytes.subarray(0,256)));
      var ext = svg ? "svg" : detectImageExtension(bytes, path);
      if (ext === "img") ext = "png";
      var item = await transform(bytes, ext, svg ? {width:0, height:0} : imageDimensions(bytes, ext, 0));
      byFile.set(path, item);
      return item;
    }
    return async function (rule) {
      var day = await get(rule.bgImage);
      var night = await get(rule.bgImageNight || rule.nightBgImage);
      return {day:day, night:night || day};
    };
  }

  // MD3's native rule has one image and a subset of the Reeden style fields.
  // Keep only portable, declarative mark data alongside the layout. Never
  // duplicate the native bitmap or serialize a book, account or local path.
  var sourceMarksPath = "orange/reeden-marks-v1.json";
  function portableMark(r) {
    if (!r || typeof r !== "object") return null;
    var out = {};
    ["name","keyword","target","styleMode","styleType","styleColorType","styleCssText",
      "sampleText","groupName"].forEach(function (k) {
      if (typeof r[k] === "string") out[k] = r[k];
    });
    if (Number.isInteger(r.styleColorType) && r.styleColorType >= 0 && r.styleColorType < 256) out.styleColorType = r.styleColorType;
    ["isRegex","isMultiline","caseSensitive","titleOnly","matchAcrossParagraphs","applyToStyledBooks"].forEach(function (k) {
      if (typeof r[k] === "boolean") out[k] = r[k];
    });
    if (typeof r.replacement === "string") out.replacement = sanitizeReplacementHtml(r.replacement);
    var opts = parseNested(r.options);
    if (opts && typeof opts === "object") {
      var allowed = {};
      Object.keys(opts).forEach(function (k) {
        if (k === "match" && opts.match && typeof opts.match === "object") {
          var match = {};
          Object.keys(opts.match).forEach(function (field) {
            var value = opts.match[field];
            if (typeof value !== "string") return;
            if (field === "scope" && /^(paragraph|inline|chapter)$/.test(value)) match.scope=value;
            if (field === "parity" && /^(odd|even)$/.test(value)) match.parity=value;
          });
          if (Object.keys(match).length) allowed.match = match;
        } else if ((k === "classes" || k === "keyframes") && typeof opts[k] === "string") allowed[k] = opts[k];
      });
      if (Object.keys(allowed).length) out.options = typeof r.options === "string" ? JSON.stringify(allowed) : allowed;
    }
    // Allow the reader's image IDs. External URLs and executable actions
    // are not part of a portable highlight style.
    var css = [out.styleCssText,opts && opts.classes,opts && opts.keyframes].join(" ");
    if (css.length > 262144 || /@import\b|expression\s*\(|(?:https?|javascript|file|content|data):|url\s*\(\s*['"]?\s*(?:\/|\\|\.\.)/i.test(css)) return null;
    if (typeof out.keyword !== "string" && !out.titleOnly && out.target !== "title") return null;
    return out;
  }
  function originalRuleStamp(rule, imageHash) {
    var visible = Object.assign({},rule);
    delete visible.enabled; // Activation and rule order belong to the current layout.
    return md5Hex(encoder.encode(JSON.stringify([md3RuleDedupeSignature(visible,imageHash),rule.name,rule.sampleText])));
  }
  async function sourceMarkIndex(zip, warnings) {
    var map = new Map(), file = zip && zip.file(sourceMarksPath);
    if (!file) return map;
    try {
      if (file._data && file._data.uncompressedSize > 8*1024*1024) throw Error();
      var metadata = await readJson(zip,sourceMarksPath);
      if (!metadata || metadata.version !== 1 || !Array.isArray(metadata.rules)) throw Error();
      metadata.rules.forEach(function (r) {
        if (r && typeof r.id === "string") map.set(r.id,map.has(r.id) ? null : r);
      });
    } catch (_) {
      if (warnings) warnings.push("高亮原稿信息无法读取，已使用当前排版里的规则。");
    }
    return map;
  }
  async function saveOriginalImage(zip,raw) {
    var bytes = await gunzipBytes(decodeBase64Safe(raw));
    if (!bytes || !usableReaderImage(bytes)) return null;
    var type = detectImageExtension(bytes);
    if (!/^(png|jpg|gif|webp)$/.test(type)) return null;
    var name = md5Hex(bytes).toLowerCase()+"."+type;
    zip.file("orange/marks/"+name,bytes);
    return name;
  }
  async function storeSourceMarks(zip, additions, index, warnings) {
    if (!additions.length) return;
    var records = index || new Map(), missing = 0;
    // A layout exported by an earlier build may store block rules only in
    // its sidecar. On re-import, replace exactly one matching backup for
    // each native entry. The name alone never identifies a rule.
    var detached = new Map();
    function markKey(mark, dayHash) {
      return JSON.stringify([mark.day, mark.mode, mark.night, dayHash, mark.imageNight]);
    }
    if (index) records.forEach(function (mark,id) {
      if (!mark || !mark.detached) return;
      if (mark.imageDay && !/^[a-f0-9]{32}\.(png|jpg|gif|webp)$/.test(mark.imageDay)) return;
      var key = markKey(mark, mark.imageDay ? mark.imageDay.slice(0,32) : "");
      if (!detached.has(key)) detached.set(key, []);
      detached.get(key).push(id);
    });
    for (var i=0;i<additions.length;i++) {
      var pair=additions[i], rule=pair.rule, source=pair.source;
      if (!source || !rule.id) continue;
      var day=portableMark(source.rule);
      if (!day) { missing++; continue; }
      var art = extractRawRuleBgBase64(source.rule,parseReedenCss(ruleStyle(source.rule)));
      var entry={id:rule.id, day:day, mode:source.mode || ""};
      if (pair.key) entry.key=pair.key;
      if (art && !rule.bgImage) { missing++; continue; }
      entry.stamp=originalRuleStamp(rule,pair.imageHash || "");
      if (source.enabled && !pair.canEnable && rule.enabled === false) entry.suspended = true;
      if (source.darkRule) {
        var dark=portableMark(source.darkRule);
        if (!dark) { missing++; continue; }
        var other=extractRawRuleBgBase64(source.darkRule,parseReedenCss(ruleStyle(source.darkRule)));
        if (other !== art || JSON.stringify(day) !== JSON.stringify(dark)) entry.night=dark;
        if (other !== art) {
          entry.imageNight=false;
          if (other) {
            entry.imageNight=await saveOriginalImage(zip,other);
            if (!entry.imageNight) { missing++; continue; }
            if (entry.imageNight.slice(0,32) === pair.imageHash) delete entry.imageNight;
          }
        }
      }
      if (detached.size) {
        var prior = detached.get(markKey(entry, pair.imageHash || ""));
        if (prior && prior.length) records.delete(prior.shift());
      }
      records.set(rule.id,entry);
    }
    if (warnings && missing) warnings.push("有 "+missing+" 条高亮无法完整备份原样式，请保管源文件。");
    if (records.size) zip.file(sourceMarksPath,compactJson({version:1,rules:Array.from(records.values()).filter(Boolean)}));
  }
  async function originalMarks(layout, entries, warnings, forArchive) {
    var restored=new Map();
    var zip=layout.zip, records=await sourceMarkIndex(zip,warnings);
    if (!records.size) return restored;
    var cache=new Map(), ignored=0;
    async function image(path) {
      if (!path || !zip.file(path)) throw Error();
      if (cache.has(path)) return cache.get(path);
      var bytes=await fileBytes(zip,path);
      if (!usableReaderImage(bytes) || !/^(png|jpg|gif|webp)$/.test(detectImageExtension(bytes))) throw Error();
      var img={bytes:bytes,hash:md5Hex(bytes).toLowerCase()};
      cache.set(path,img);
      return img;
    }
    async function hydrate(mark,img,rule) {
      var r=portableMark(mark);
      if (!r) throw Error();
      if (img) {
        if (!img.encoded) img.encoded=bytesToBase64(forArchive ? img.bytes : (await gzipBytes(img.bytes) || img.bytes));
        r.backgroundImageData=img.encoded;
        if (!forArchive) {
          var key=String(r.styleCssText || "").match(/url\(\s*["']?([a-z0-9_-]{1,128})["']?\s*\)/i);
          if (key) { r.images=Object.create(null); r.images[key[1]]=img.encoded; }
        }
      }
      r.enabled=rule.enabled !== false;
      r.sortOrder=rule.position;
      return r;
    }
    async function originalImage(name) {
      if (typeof name !== "string" || !/^[a-f0-9]{32}\.(png|jpg|gif|webp)$/.test(name)) throw Error();
      var art=await image("orange/marks/"+name);
      if (art.hash !== name.slice(0,32)) throw Error();
      return art;
    }
    var candidates=entries.slice(),held=[];
    var existingIds=new Set((layout.config.highlightRules || []).map(function (r) { return r && r.id; }));
    records.forEach(function (rec, id) {
      if (!rec || !rec.detached || existingIds.has(id)) return;
      var d=rec.detached;
      if (!Number.isSafeInteger(d.position) || d.position<0 || typeof d.enabled!=="boolean") { ignored++; return; }
      candidates.push({hr:{id:id,enabled:d.enabled,position:d.position}, held:true});
    });
    for (var i=0;i<candidates.length;i++) {
      var rule=candidates[i].hr, rec=records.get(rule.id);
      if (!rec || !!rec.detached!==!!candidates[i].held) continue;
      try {
        var day=null;
        if (rec.detached) {
          if (rec.imageDay) day=await originalImage(rec.imageDay);
        } else {
          if (rule.bgImage) day=await image(resolveLayoutAsset(zip,rule.bgImage,layout.configPath));
          if (originalRuleStamp(rule,day ? day.hash : "") !== rec.stamp) { ignored++; continue; }
        }
        var night=rec.imageNight===false ? null : rec.imageNight ? await originalImage(rec.imageNight) : day;
        var lightRule=await hydrate(rec.day,day,rule);
        var info=normalizeReedenRuleMatch(lightRule);
        if (!info) throw Error();
        if (rec.suspended && info.alternating && !info.missing) lightRule.enabled=true;
        var darkRule=rec.night ? await hydrate(rec.night,night,rule) : null;
        if (darkRule) darkRule.enabled=lightRule.enabled;
        if (rec.detached) {
          if (info.targetScope===1 || ![lightRule,darkRule].some(function (mark) {
            return mark && /^block$/i.test(parseReedenCss(ruleStyle(mark)).display);
          })) throw Error();
          rule.targetScope=info.targetScope;
          rule.name=lightRule.name;
          rule.pattern=String(lightRule.keyword || "");
          held.push(candidates[i]);
        }
        restored.set(rule,{id:rule.id,rule:lightRule,darkRule:darkRule,
          mode:rec.mode==="light" || rec.mode==="dark" ? rec.mode : ""});
      } catch (_) { ignored++; }
    }
    held.sort(function (a,b) { return a.hr.position - b.hr.position; });
    held.forEach(function (slot) { entries.splice(Math.min(slot.hr.position,entries.length),0,slot); });
    if (ignored) warnings.push("有 "+ignored+" 条高亮已修改或原素材不完整，保留当前 MD3 规则。");
    if (restored.size) warnings.push("已从排版包恢复 "+restored.size+" 条 Reeden 高亮原稿。");
    return restored;
  }

  // Reeden binds every ID in a colour schema, even if the rule is disabled
  // globally. Keep inactive variants outside both schemas. Numeric MD3
  // details are optional and only used while the rendered rule still matches.
  var ruleSheetPath = "orange/highlights-v1.json";
  // Binding a rule into a theme may itself increase the page margins.
  // A second conversion must not count that allowance as fresh free space.
  // Only reuse measurements if the user kept the same layout and palette.
  function markLayoutKey(theme, day, night) {
    var modes = [day,night].map(function (mode,i) {
      if (!mode || !mode.schema) return null;
      var layout = mode.layout || {};
      var palette = reedenHighlightPalette(theme[modeKey(!!i)],mode.schema,!!i);
      return [layout.fontSize,layout.txtTitleFontSizeDiff,layout.paddingLeft,layout.paddingRight,
        layout.letterSpacing,layout.lineSpacing,layout.paragraphSpacing,palette];
    });
    return md5Hex(encoder.encode(compactJson(modes)));
  }
  var markFields = {
    bgImageFit:[0,3], bgImageScale:[.01,16], fontWeight:[0,1000], fontSizeOffset:[-128,128],
    npLeft:[0,1], npRight:[0,1], npTop:[0,1], npBottom:[0,1], borderRadius:[0,512], borderWidth:[0,128],
    underlineMode:[0,7], underlineOffset:[-256,256], underlineWidth:[0,128],
    letterSpacingBefore:[-256,256], letterSpacingAfter:[-256,256],
    lineSpacingTop:[-256,256], lineSpacingBottom:[-256,256],
    bgLengthOffsetLeft:[-256,256], bgLengthOffsetRight:[-256,256]
  };
  function markDetails(src) {
    var obj = {};
    Object.keys(markFields).forEach(function (k) {
      var range = markFields[k], v = src[k];
      if (typeof v === "number" && v >= range[0] && v <= range[1]) obj[k] = v;
    });
    ["isItalic","manualNineSlice","matchAcrossParagraphs"].forEach(function (k) {
      if (typeof src[k] === "boolean") obj[k] = src[k];
    });
    ["textColor","bgColor","borderColor","underlineColor"].forEach(function (base) {
      [base, base + "Night"].forEach(function (k) {
        if (Number.isInteger(src[k]) && (src[k]|0) === src[k]) obj[k] = src[k];
      });
    });
    if (typeof src.sampleText === "string" && src.sampleText.length <= 8192) obj.sampleText = src.sampleText;
    if (src.underlineMode === 5 && strokePath(src.underlineSvgPath)) obj.underlineSvgPath = src.underlineSvgPath;
    return obj;
  }
  function redExpression(hr) {
    var guarded = md3ParagraphSource(hr);
    var rawPattern = guarded ? guarded.pattern : String(hr.pattern || "");
    // Reading one chapter as input does not make ^ and $ match each line.
    // Only an explicit regex flag can change the anchor semantics.
    var isMultiline = false;
    var flags = "", flag;
    while ((flag = rawPattern.match(/^\(\?([imsu]+)\)/))) {
      flags += flag[1];
      rawPattern = rawPattern.slice(flag[0].length);
    }
    if (flags.indexOf("m") >= 0) isMultiline = true;
    if (flags.indexOf("s") >= 0) {
      // Dart has no leading (?s) flag. Expand only unescaped dots outside classes.
      var inClass = false;
      rawPattern = rawPattern.replace(/\\[\s\S]|[\[\].]/g, function (token) {
        if (token === "[") inClass = true;
        if (token === "]") inClass = false;
        return token === "." && !inClass ? "[\\s\\S]" : token;
      });
    }
    var whole = Number(hr.targetScope) === 1 && (!rawPattern.trim() || rawPattern.trim() === "^.+$");
    return {keyword: whole ? "" : (rawPattern.trim() ? rawPattern : "(?!)"), isRegex: !whole,
      titleOnly: whole, caseSensitive: flags.indexOf("i") < 0, isMultiline: isMultiline};
  }
  function redRuleKey(r, version) {
    var fields = [r.keyword, r.target, r.isRegex, r.titleOnly, r.caseSensitive,
      r.isMultiline, r.styleMode, r.styleType, r.styleCssText, r.replacement, r.options, !!r.backgroundImageData];
    // Version 1 sheets did not record edits to the actual bitmap. Continue
    // accepting their checksum, but fingerprint both images on new exports.
    if (version === 2) {
      var art = extractRawRuleBgBase64(r,parseReedenCss(ruleStyle(r)));
      fields.push(r.name, r.matchAcrossParagraphs, r.styleColorType, r.sampleText, art ? md5Hex(encoder.encode(art)) : "");
    }
    return md5Hex(encoder.encode(JSON.stringify(fields)));
  }
  async function restoreMarkDetails(zip, list, append, warnings, layoutKey) {
    if (!zip || !zip.file(ruleSheetPath)) return;
    var sheet;
    try { sheet = await readJson(zip,ruleSheetPath); } catch (_) {}
    if (!sheet || sheet.version !== 1 || !Array.isArray(sheet.data) || !Array.isArray(sheet.styles)) {
      warnings.push("附带的高亮编辑信息不完整，已按实际绑定的规则转换。");
      return;
    }
    var byId = new Map();
    sheet.styles.forEach(function (it,i) {
      if (it && typeof it.id === "string") byId.set(it.id,{item:it,order:i});
    });
    var drafts = [];
    sheet.data.forEach(function (r) {
      if (!r || typeof r.id !== "string" || !byId.has(r.id)) return;
      var rule = Object.assign({},r,{enabled:false});
      drafts.push({id:r.id,rule:rule,order:drafts.length,fromBound:false});
    });
    if (drafts.length) append(drafts,"draft");
    var order = -1, unchanged = true;
    list.forEach(function (item) {
      var rule = item.rule || item.lightRule;
      var entry = byId.get(item.id || rule.id);
      if (!entry || entry.item.day !== redRuleKey(rule,entry.item.keyVersion)) { unchanged = false; return; }
      var note = entry.item;
      if (!item.hasLight && !item.darkRule && rule.enabled === false && typeof note.nightCss === "string") {
        item.darkRule = Object.assign({},rule,{styleCssText:note.nightCss});
      }
      if (note.original && note.nightRule && !item.hasLight && !item.darkRule && rule.enabled === false) {
        item.darkRule = Object.assign({},note.nightRule,{enabled:false});
      }
      if (note.night !== redRuleKey(item.darkRule || rule,note.keyVersion)) { unchanged = false; return; }
      if (item.hasLight && entry.order < order) unchanged = false;
      if (item.hasLight) order = entry.order;
      item.rank = entry.order;
      if (note.original) {
        if (layoutKey && layoutKey === sheet.layoutKey) item.originalLayout = markDetails(note);
        return;
      }
      if (item.parity) return; // Archive counts paragraphs itself.
      item.md3 = markDetails(note);
      if (typeof note.pattern === "string" && note.pattern.trim()) {
        var check = redExpression({pattern:note.pattern, targetScope:rule.target === "title" ? 1 : 2, matchAcrossParagraphs:note.matchAcrossParagraphs});
        if (Object.keys(check).every(function(k) { return rule[k] === check[k]; })) item.md3.pattern = note.pattern;
      }
    });
    if (unchanged) list.sort(function (a,b) { return a.rank - b.rank; });
    if (drafts.length) warnings.push("已保留 " + drafts.length + " 条未绑定高亮，可在规则列表中编辑。");
  }
  async function convertMd3HighlightRulesToReeden(layoutParsed, warnings) {
    warnings = Array.isArray(warnings) ? warnings : [];
    var config = layoutParsed && layoutParsed.config || {};
    var active = activeMd3Rules(config, true);
    var rules = active.items;
    var originals = await originalMarks(layoutParsed,rules,warnings,false);
    var sheet = {version:1,type:"highlightRule",data:[],styles:[]}, ids = new Set();

    var baseSize = Math.max(8, number(config.textSize, 17));
    var light = { ids: [], entries: [] };
    var dark = { ids: [], entries: [] };
    var fontOnlyCount = 0;
    var noteFlags = { customFont: false, svgSkip: false };
    var readArtwork = ruleArtwork(layoutParsed, warnings, async function (bytes, ext, dims) {
      if (ext === "svg") { noteFlags.svgSkip = true; return null; }
      if (bytes.length <= 16) return null;
      var gz = await gzipBytes(bytes);
      return { id:md5Hex(bytes).toUpperCase(), content:bytesToBase64(gz || bytes), dims:dims };
    });

    for (var i = 0; i < rules.length; i += 1) {
      var hr = rules[i].hr, src = originals.get(hr);
      var targetScope = Number(hr.targetScope);
      var targetStr = targetScope === 1 ? "title" : (targetScope === 2 ? "body" : "all");
      var isTitleOnly = targetScope === 1;
      var match = redExpression(hr);
      var keyword = match.keyword;
      var paragraphSource = md3ParagraphSource(hr);
      var paused = src ? !src.rule.enabled : hr.enabled === false || (!isTitleOnly && !String(hr.pattern || "").trim());
      if (hr.fontPath) noteFlags.customFont = true;
      var artwork = src ? {day:null,night:null} : await readArtwork(hr);
      var uModeNum = Number(hr.underlineMode) || 0;
      if (hr.fontPath && !artwork.day && !artwork.night &&
          !md3RuleCss(hr,false,false,baseSize).length && !md3RuleCss(hr,true,false,baseSize).length) fontOnlyCount++;

      function buildRuleForMode(isNightMode) {
        var art = isNightMode ? artwork.night : artwork.day;
        var bgBase64 = art && art.content, assetId = art && art.id, dims = art && art.dims;
        var decls = [];
        if (bgBase64) {
          decls.push('background-image: url("' + assetId + '")');
          decls.push("background-position: center");
          decls.push("background-repeat: no-repeat");
          var fitNum = Number(hr.bgImageFit);
          var bgSizeCss = fitNum === 1 ? "contain" : (fitNum === 2 ? "cover" : "100% 100%");
          decls.push("background-size: " + bgSizeCss);
          if (fitNum === 3 && dims.width > 0 && dims.height > 0) {
            var nsVal = md3NineSliceToReeden(hr, dims.width, dims.height);
            if (nsVal) {
              decls.push("reeden-background-nine-slice: " + nsVal);
              decls.push("--md3-center-scale: " + number(hr.bgImageScale, 1));
            }
            if (hr.bgImageScale != null && Number.isFinite(Number(hr.bgImageScale)) && Math.abs(Number(hr.bgImageScale) - 1) >= 0.01) {
              decls.push("reeden-background-nine-slice-scale: " + Math.round(Math.max(30, Math.min(300, Number(hr.bgImageScale) * 100))) + "%");
            }
          }
        }
        decls.push("display: " + ((isTitleOnly && !keyword && bgBase64) || (paragraphSource && paragraphSource.block) ? "block" : "inline"));
        var bgCss = md3RuleColor(hr, "bgColor", isNightMode);
        var keepAdvance = Boolean(bgBase64) || bgCss == null || Number(hr.bgLengthOffsetLeft) < 0 || Number(hr.bgLengthOffsetRight) < 0;
        decls = decls.concat(md3RuleCss(hr, isNightMode, Boolean(bgBase64), baseSize, keepAdvance));

        var styleType = (bgBase64 || bgCss) ? "background" : (uModeNum > 0 ? (({
          1:"underline",2:"dashed",3:"wavy",4:"double",5:"dotted",6:"strikethrough",7:"halfBackground"
        })[uModeNum] || "underline") : "textColor");
        var outRule = {
          name: String(hr.name || "").trim() || ("高亮规则 " + (i + 1)),
          keyword: keyword, isRegex:match.isRegex, isMultiline:match.isMultiline,
          titleOnly:match.titleOnly, caseSensitive:match.caseSensitive,
          target: targetStr,
          enabled: false,
          sortOrder: number(hr.position, i),
          global: true,
          styleType: styleType,
          styleColorType: "accent",
          styleMode: "advanced",
          styleCssText: decls.join("; ") + ";"
        };
        if (paragraphSource) outRule.options = compactJson({match:{scope:"paragraph",parity:paragraphSource.parity}});
        if (bgBase64) {
          outRule.backgroundImageData = bgBase64;
          var imgMap = Object.create(null);
          imgMap[assetId] = bgBase64;
          outRule.images = imgMap;
        }
        return outRule;
      }

      var rawIdStr = String(hr.id || "");
      var lightId = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(rawIdStr) ? rawIdStr : makeReedenId();
      if (ids.has(lightId)) lightId = makeReedenId();
      ids.add(lightId);
      var lightRule = src ? Object.assign({},src.rule,{enabled:false,global:true}) : buildRuleForMode(false);
      var darkRule = src ? (src.darkRule ? Object.assign({},src.darkRule,{enabled:false,global:true}) : lightRule) : buildRuleForMode(true);
      var hasDistinctNightColor = src ? !!src.darkRule : darkRule.styleCssText !== lightRule.styleCssText;
      var note = Object.assign(markDetails(hr), src ? {original:true} : {}, {
        id:lightId, keyVersion:2, day:redRuleKey(lightRule,2), night:redRuleKey(darkRule,2), pattern:String(hr.pattern || "")
      });
      sheet.styles.push(note);
      if (paused) {
        if (src && src.darkRule) note.nightRule = darkRule;
        else if (hasDistinctNightColor) note.nightCss = darkRule.styleCssText;
        sheet.data.push(Object.assign({id:lightId},lightRule));
        continue;
      }
      if (!src || src.mode !== "dark") {
        light.ids.push(lightId);
        light.entries.push({ id: lightId, rule: lightRule });
      }
      if (src && src.mode === "light") continue;
      if (hasDistinctNightColor && (!src || src.mode !== "dark")) {
        var darkId = makeReedenId();
        dark.ids.push(darkId);
        dark.entries.push({ id: darkId, rule: darkRule });
      } else {
        dark.ids.push(lightId);
        dark.entries.push({ id: lightId, rule: darkRule });
      }
    }

    var count = sheet.styles.length - sheet.data.length;
    if (count) warnings.push("已将 MD3 排版中启用的 " + count + " 条高亮规则转换为 Reeden 内嵌高亮规则。");
    if (sheet.data.length) warnings.push("另有 " + sheet.data.length + " 条停用或未填词的高亮随包保存，不在 Reeden 中启用。");
    if (fontOnlyCount) warnings.push("仅指定字体的 " + fontOnlyCount + " 条规则已保留，字体尚未绑定。请在 Reeden 导入字体并为规则选择字体。");
    else if (noteFlags.customFont) warnings.push("部分高亮规则使用本机字体，Reeden 已保留其他样式并沿用主题字体。");
    if (noteFlags.svgSkip) warnings.push("MD3 高亮规则引用的 SVG 背景图在 Reeden 中不支持直接内嵌，已保留其余文字/底色样式。");
    return { light:light, dark:dark, count:count, disabledCount:sheet.data.length, sheet:sheet };
  }

  function resolveInlineCssTokens(value, palette) {
    return String(value || "").replace(/\{([A-Za-z][A-Za-z0-9_-]*(?:\s*\|\s*(?:a|alpha)\s*:\s*[\d.]+%?)?)\}/g, function (match) {
      var argb = resolveReedenColor(match, palette);
      if (!argb) return match;
      return signedIntToCssColor(colorToSignedInt(argb)) || match;
    });
  }
  function sliceAxis(start, end, size) {
    // Keep a single source pixel at the seam even on large artwork. A
    // fixed 0.5% minimum used to blur several columns of the decoration.
    var span=start+end;
    var maxPercent=size>256 ? 100-100/size : 99.5;
    var units=size>256 && size-span<=2 ? 10000 : 100;
    var ratio=span ? Math.min(100/size,maxPercent/span) : 0;
    return [start,end].map(function(n){return Math.round(n*ratio*units)/units;});
  }
  // A card has one writing area for the entire paragraph. Fit its original
  // text box to the space left after the margins, even on narrow screens.
  // The editor reuses the same rule when moving a guide on an imported card.
  function cardFrameMetrics(info, css, baseSize) {
    var w=info.imgW, h=info.imgH;
    if (!(w>=160 && h>=160)) return null;
    var scale=number(info.rawScale,1)/Math.max(2,w/270,h/480);
    var px=function (x) {return Math.round(x*10)/10+"px";};
    var sides=["Top","Right","Bottom","Left"];
    var widths=sides.map(function (s,i) {
      return px(Math.round(info["np"+s]*(i%2?w:h))*scale);
    });
    var result={widths:widths.join(" "), padding:"", margins:[]};
    if (!info.content) return result;
    var font=css && parseCssLengthPx(css["font-size"],baseSize) || baseSize;
    if (css) {
      // Keep about nine glyphs of usable width before allocating the outer
      // margins. Let a left/right aligned pair yield in the authored ratio.
      var values = ["margin-left","margin-right"].map(function (prop) {
        var v=String(css[prop] || "").trim();
        var percent=/^([\d.]+)%$/.exec(v);
        var weight=percent ? Number(percent[1])*2.7 : parseCssLengthPx(v,font);
        if (!(weight>0)) return null;
        return {prop:prop, weight:weight, css:percent ? v : px(weight)};
      });
      var total=values.reduce(function (n,v) {return n+(v ? v.weight : 0);},0);
      var ink=1-Math.min(.32,info.content.npLeft)-Math.min(.32,info.content.npRight);
      if (total) result.margins.push("--orange-frame-room:max(0px, 100% - "+preciseLayoutValue(9/ink,16)+"em)");
      var margins=values.map(function (v) {
        if (!v) return "0px";
        var share=preciseLayoutValue(v.weight/total,0);
        var width="min("+v.css+", 30%, calc(var(--orange-frame-room) * "+share+"))";
        result.margins.push(v.prop+":"+width);
        return width;
      });
      result.margins.push("--orange-frame-width:calc(100% - "+margins.join(" - ")+")");
    }
    var available="var(--orange-frame-width, 100%)";
    result.padding=sides.map(function (s,i) {
      var distance=info.content["np"+s]*(i%2?w:h);
      var keep=css && parseCssLengthPx(css["padding-"+s.toLowerCase()],font) || 0;
      var ratio=Math.max(0,preciseLayoutValue(distance/w,0));
      var fitted="min("+px(distance*scale)+", calc("+available+" * "+ratio+"))";
      if (keep>0) {
        var author=px(keep);
        if (i%2) author="min("+author+", calc(("+available+" - 9em) * .5))";
        fitted="max("+author+", "+fitted+")";
      }
      // Preserve a usable writing area on a split screen or with large text.
      return i%2 ? "min(calc("+available+" * .32), "+fitted+")" : fitted;
    }).join(" ");
    return result;
  }
  function frameWidths(sides,unit) {
    // Each cloned line fragment needs a stretchable centre, even if it
    // contains a single glyph. Constrain opposite caps proportionally.
    return sides.map(function(n,i){
      var sum=n+sides[(i+2)%4];
      if (!sum || !n) return "0";
      return "min("+unit(n)+", "+(Math.floor(9800*n/sum)/100)+"%)";
    }).join(" ");
  }
  function sanitizeTemplateCss(cssText, palette, imageVarName, nineSliceInfo, baseSize, ruleFontFamily, fragmentBackground) {
    var css = parseReedenCss(cssText || "");
    var decls = [];
    var safeProps = [
      "color", "background-color", "display", "width", "max-width", "float",
      "text-align", "text-indent", "font-weight", "font-style", "font-size",
      "line-height", "letter-spacing", "text-decoration", "text-decoration-line",
      "text-decoration-style", "text-decoration-color", "text-decoration-thickness", "text-underline-offset",
      "text-shadow", "-webkit-text-stroke", "-webkit-text-stroke-width", "-webkit-text-stroke-color",
      "border-radius", "border-width", "border-style", "border-color",
      "border-top", "border-right", "border-bottom", "border-left",
      "box-shadow", "padding", "padding-top", "padding-right", "padding-bottom", "padding-left",
      "margin", "margin-top", "margin-right", "margin-bottom", "margin-left",
      "opacity", "vertical-align", "white-space", "word-break", "box-sizing"
    ];
    if (css.__isGradientText === "1") {
      safeProps.push("background-image", "background", "background-clip", "-webkit-background-clip", "-webkit-text-fill-color");
    } else if (css.__hasGradient === "1" && !imageVarName) {
      safeProps.push("background-image", "background");
    }
    var hasBoxImage = Boolean(imageVarName);
    for (var pi = 0; pi < safeProps.length; pi += 1) {
      var prop = safeProps[pi];
      var val = css[prop];
      if (!val) continue;
      if (/^(left|right)$/.test(css.float)) {
        // A drop cap owns its own line box. Reeden can serialize a ratio as a tiny length.
        if (prop === "text-indent") val = "0";
        if (prop === "line-height") {
          var ratio = parseFloat(val);
          if (/px$/i.test(val)) ratio /= Math.max(10, number(baseSize,17));
          else if (/%$/.test(val)) ratio /= 100;
          if (ratio < .75) val = "1.05";
        }
      }
      // The paged host rejects blocks crossing the top of a flow region.
      if ((prop === "margin-top" || prop === "margin-bottom") && parseFloat(val) < 0) val = "0px";
      if (hasBoxImage && (prop === "background-color" || prop === "border-width" || prop === "border-style" || prop === "border-color")) continue;
      if (/[<>]|expression\s*\(|behavior\s*:|javascript\s*:/i.test(val)) continue;
      if (/url\(\s*["']?\s*(?:https?:|file:|content:|data:)/i.test(val)) continue;
      val = resolveInlineCssTokens(val, palette);
      if (/\{[A-Za-z]/.test(val)) continue;
      if (/color|border|shadow|stroke|decoration|background/i.test(prop)) {
        val = val.replace(/#([0-9a-f]{2})([0-9a-f]{6})\b/gi, function (_, aa, rgb) {
          var alpha = parseInt(aa, 16);
          if (alpha === 255) return "#" + rgb.toUpperCase();
          var r = parseInt(rgb.slice(0, 2), 16), g = parseInt(rgb.slice(2, 4), 16), b = parseInt(rgb.slice(4, 6), 16);
          return "rgba(" + r + "," + g + "," + b + "," + (Math.round(alpha / 255 * 1000) / 1000) + ")";
        });
      }
      if (prop === "background-color" && isHalfMark(css)) decls.push("background-image: " + halfMarkFill(val));
      else decls.push(prop + ": " + val);
    }
    var reedenBold = Number(css["reeden-font-bold"]);
    var rawWeight = Number(css["font-weight"]);
    if (Number.isFinite(reedenBold) && reedenBold >= 3 && (!Number.isFinite(rawWeight) || rawWeight < 400)) {
      decls.push("font-weight: " + Math.min(900, Math.round(reedenBold * 100 + 200)));
    }
    if (ruleFontFamily) {
      decls.push('font-family: "' + ruleFontFamily + '", serif');
    }
    if (imageVarName) {
      if (nineSliceInfo && nineSliceInfo.imgW > 0 && nineSliceInfo.imgH > 0 && fragmentBackground !== "slice" && !fragmentBackground) {
        var imgW = nineSliceInfo.imgW, imgH = nineSliceInfo.imgH;
        var leftPx = Math.max(0, Math.round(nineSliceInfo.npLeft * imgW));
        var rightPx = Math.max(0, Math.round(nineSliceInfo.npRight * imgW));
        if (leftPx + rightPx >= imgW) {
          leftPx = Math.max(0, Math.min(leftPx, imgW - 1));
          rightPx = Math.max(0, Math.min(rightPx, imgW - 1 - leftPx));
        }
        var topPx = Math.max(0, Math.round(nineSliceInfo.npTop * imgH));
        var bottomPx = Math.max(0, Math.round(nineSliceInfo.npBottom * imgH));
        if (topPx + bottomPx >= imgH) {
          topPx = Math.max(0, Math.min(topPx, imgH - 1));
          bottomPx = Math.max(0, Math.min(bottomPx, imgH - 1 - topPx));
        }
        var card = css.display === "block" || nineSliceInfo.isBlock ? cardFrameMetrics(nineSliceInfo,css,baseSize) : null;
        var density = imgH / (Math.max(10, number(baseSize, 17)) * 1.2);
        var nsScale = number(nineSliceInfo.scale, 1);
        var round1 = function (v) { return Math.round(v * 10) / 10; };
        var dTop = round1((topPx / density) * nsScale);
        var dRight = round1((rightPx / density) * nsScale);
        var dBottom = round1((bottomPx / density) * nsScale);
        var dLeft = round1((leftPx / density) * nsScale);
        var horizontal = sliceAxis(leftPx,rightPx,imgW);
        var vertical = sliceAxis(topPx,bottomPx,imgH);
        var leftPct=horizontal[0], rightPct=horizontal[1], topPct=vertical[0], bottomPct=vertical[1];
        decls.push("border-style: solid");
        decls.push("border-color: transparent");
        decls.push("border-width: 0");
        decls.push("border-image-source: var(--" + imageVarName + ")");
        decls.push("border-image-slice: " + topPct + "% " + rightPct + "% " + bottomPct + "% " + leftPct + "% fill");
        decls.push("border-image-width: " + (card ? card.widths : dTop + "px " + dRight + "px " + dBottom + "px " + dLeft + "px"));
        // The CSS border-image algorithm scales all four caps together
        // when a card is too short or narrow. Independent percentage caps
        // here would squeeze only one axis of the illustration.
        if (!card) decls.push("border-image-width: " + frameWidths([dTop,dRight,dBottom,dLeft],function(n){return n+"px";}));
        decls.push("border-image-outset: 0");
        decls.push("border-image-repeat: stretch");
        if (card && card.padding) {
          decls.push.apply(decls,card.margins);
          decls.push("padding:"+card.padding);
        } else if (nineSliceInfo.content && !css.padding) {
          var box = nineSliceInfo.content;
          var cTop = round1((box.npTop * imgH / density) * nsScale);
          var cRight = round1((box.npRight * imgW / density) * nsScale);
          var cBottom = round1((box.npBottom * imgH / density) * nsScale);
          var cLeft = round1((box.npLeft * imgW / density) * nsScale);
          var hasAnySide = Boolean(css["padding-top"] || css["padding-right"] || css["padding-bottom"] || css["padding-left"]);
          if (!hasAnySide) {
            if (cTop > 0 || cRight > 0 || cBottom > 0 || cLeft > 0) {
              decls.push("padding: " + cTop + "px " + cRight + "px " + cBottom + "px " + cLeft + "px");
            }
          } else {
            if (!css["padding-top"] && cTop > 0) decls.push("padding-top: " + cTop + "px");
            if (!css["padding-right"] && cRight > 0) decls.push("padding-right: " + cRight + "px");
            if (!css["padding-bottom"] && cBottom > 0) decls.push("padding-bottom: " + cBottom + "px");
            if (!css["padding-left"] && cLeft > 0) decls.push("padding-left: " + cLeft + "px");
          }
        }
      } else if (fragmentBackground !== "slice") {
        decls.push("background-image: var(--" + imageVarName + ")");
        decls.push("background-repeat: no-repeat");
        decls.push("background-position: " + (css["background-position"] || "center"));
        decls.push("background-size: " + (css["background-size"] || "100% 100%"));
      }
      decls.push("box-decoration-break: clone");
      decls.push("-webkit-box-decoration-break: clone");
    }
    return decls.join("; ");
  }
  // Restrict animation to the imported inline mark. An app can supply the
  // same animation name for multiple rules, with different day/night steps.
  function templateRuleExtras(classes, palette, size, css, options, suffix) {
    var animation = css.animation || "";
    var frames = String(options && options.keyframes || "").replace(/\/\*[\s\S]*?\*\//g,"");
    if (!classes && !(frames && animation)) return null;
    return function (cls) {
      var out = sanitizeTemplateOptionClasses(classes, cls, palette, size);
      if (!animation || !frames || !/^[\w .,%()+-]+$/.test(animation) ||
          /(?:url|image-set|expression|attr|var)\s*\(/i.test(animation)) return out;
      var re = /@(?:-webkit-)?keyframes\s+([a-z_][\w-]*)\s*\{((?:[^{}]|\{[^{}]*\})*)\}/gi, item;
      var parts = splitCssTokens(animation);
      while ((item = re.exec(frames))) {
        var nameIndex = parts.indexOf(item[1]);
        if (nameIndex < 0) continue;
        var step, body = [], blocks = /([^{}]+)\{([^{}]*)\}/g;
        while ((step = blocks.exec(item[2]))) {
          var offsets = step[1].split(",").map(function(x) { return x.trim(); });
          if (!offsets.every(function (p) { return /^(from|to)$/.test(p) || (/^\d+(?:\.\d+)?%$/.test(p) && parseFloat(p)<=100); })) continue;
          var props = parseReedenCss(step[2]), decls = [];
          if (props.opacity != null && isFinite(+props.opacity)) decls.push("opacity: " + Math.min(1,Math.max(0,+props.opacity)));
          if (/^(?:(?:translate[XY]?|scale[XY]?|rotate|skew[XY]?)\([\d.+,%\s-]+(?:px|em|deg|rem)?\)\s*)+$/i.test(props.transform)) {
            decls.push("transform: " + props.transform);
          }
          if (decls.length) body.push(offsets.join(", ") + " { " + decls.join("; ") + " }");
        }
        if (!body.length) continue;
        var id = "orange-" + cls + "-motion" + suffix;
        parts[nameIndex] = id;
        out.push("@keyframes " + id + " { " + body.join(" ") + " }");
        out.push(".cv-page ." + cls + " { animation: " + parts.join(" ") + "; }");
        out.push("@media (prefers-reduced-motion: reduce) { .cv-page ." + cls + " { animation: none; } }");
        break;
      }
      return out;
    };
  }
  function sanitizeTemplateOptionClasses(rawClasses, scopeCls, palette, baseSize) {
    if (typeof rawClasses !== "string" || !rawClasses.trim()) return [];
    // Resolve palette placeholders before splitting CSS blocks on braces.
    var cleaned = resolveInlineCssTokens(rawClasses.replace(/\/\*[\s\S]*?\*\//g, ""), palette);
    var safeSelRe = /^(?:[a-z][a-z0-9-]*|\.[a-zA-Z_-][a-zA-Z0-9_-]*)(?:\.[a-zA-Z_-][a-zA-Z0-9_-]*)*(?:::(?:before|after)|:(?:first-child|last-child|first-line|first-letter))?(?:\s*(?:>|\+|~)?\s*(?:[a-z][a-z0-9-]*|\.[a-zA-Z_-][a-zA-Z0-9_-]*)(?:\.[a-zA-Z_-][a-zA-Z0-9_-]*)*(?:::(?:before|after)|:(?:first-child|last-child))?)*$/;
    var out = [], re = /([^{}@]+)\{([^{}]+)\}/g, m;
    while ((m = re.exec(cleaned)) !== null) {
      var sels = m[1].split(",").map(function (s) { return s.trim(); }).filter(function (s) { return safeSelRe.test(s); });
      if (!sels.length) continue;
      var body = sanitizeTemplateCss(m[2], palette, "", null, baseSize, "", false);
      if (!body) continue;
      out.push(sels.map(function (s) { return ".cv-page ." + scopeCls + " " + s; }).join(", ") + " { " + body + " }");
    }
    return out;
  }
  // Replacements also come from hand-edited projects. Serialize only inline
  // typesetting tags, never source attributes or the contents of active tags.
  // Keep $<name> as a capture reference, even when the name is a tag.
  function sanitizeReplacementHtml(raw) {
    var s = String(raw || "");
    if (!s.trim()) return "";
    s = s.replace(/<(script|style|iframe|object|template|svg|math)\b[^>]*>[\s\S]*?<\/\1\s*>/gi, "");
    return s.replace(/\$<[\w\u0080-\uffff]+>|<\/?[a-z][^<>]*>|</gi, function (token) {
      if (token.charAt(0) === "$") return token;
      if (token === "<") return "&lt;";
      var parsed = /^<(\/?)(span|b|strong|em|i|u|s|del|sup|sub|ruby|rt|rp|rb|small|big|mark|br|wbr|code|q|bdi|bdo)(?=[\s/>])/i.exec(token);
      if (!parsed) return "";
      var tag = parsed[2].toLowerCase();
      if (tag === "br" || tag === "wbr") return parsed[1] ? "" : "<" + tag + ">";
      if (parsed[1]) return "</" + tag + ">";
      var cls = /\sclass\s*=\s*(?:"([^"]*)"|'([^']*)'|([\w-]+))/i.exec(token);
      var names = cls ? (cls[1] || cls[2] || cls[3] || "").split(/\s+/).filter(function (c) {
        return /^[\w-]+$/.test(c) && !/^(?:cv|reader|mw|op)-/.test(c);
      }) : [];
      var attr = names.length ? ' class="' + names.join(" ") + '"' : "";
      var style = /\sstyle\s*=\s*(?:"([^"]*)"|'([^']*)')/i.exec(token);
      if (style) {
        var safe = (style[1] || style[2] || "").split(";").map(function (d) { return d.trim(); }).filter(function (d) {
          return /^(?:color|background-color|font-size|font-weight|font-style|letter-spacing|text-decoration(?:-line|-style|-color)?|vertical-align|opacity|border-radius|padding|margin)\s*:\s*[\w .,%#()+/-]+$/i.test(d)
            && !/\/\*|(?:url|image-set|expression|attr)\s*\(/i.test(d);
        });
        if (safe.length) attr += ' style="' + safe.join("; ") + '"';
      }
      return "<" + tag + attr + ">";
    });
  }
  function bindProgressBars(host, paint, frame) {
    function draw(event) {
      var pages = event.pages || host.pages || [];
      pages.forEach(function (page) {
        page.querySelectorAll(".cv-progress").forEach(function (bar) {
          var raw = bar.querySelector("[data-reader-field]").textContent.trim();
          var ratio = raw.match(/^(\d+)\s*[\/／]\s*(\d+)$/);
          var amount = ratio && Number(ratio[2]) ? Number(ratio[1]) * 100 / Number(ratio[2]) :
            /^\d+(?:[.,]\d+)?\s*[%％]?$/.test(raw) ? parseFloat(raw.replace(",", ".")) : NaN;
          var motion = paint && bar.getAttribute('data-op-motion');
          if (motion && !isFinite(amount)) amount = 0;
          if (!isFinite(amount)) { bar.style.removeProperty("--cv-percent"); return; }
          amount = Math.max(0, Math.min(100, amount));
          bar.style.setProperty("--cv-percent", amount + "%");
          if (motion) paint(bar, amount, frame, motion);
          var label = bar.querySelector(".cv-progress-label");
          if (label && label.getAttribute && label.getAttribute("data-cv-box")) {
            var dims = label.getAttribute("data-cv-box").split(" ").map(Number);
            var scale = Math.min(bar.clientWidth / dims[0],bar.clientHeight / dims[1]);
            var left = (bar.clientWidth - scale*dims[0])/2;
            label.textContent = Math.round(amount*10)/10 + "%";
            label.style.fontSize = scale*dims[4]+"px";
            label.style.left = left + dims[2]*scale+"px";
            label.style.top = (bar.clientHeight-scale*dims[1])/2 + dims[3]*scale+"px";
            if (dims[5]>0 && bar.clientWidth) {
              bar.style.setProperty("--cv-percent",100*(left+scale*dims[5]*amount/100)/bar.clientWidth+"%");
            }
          }
        });
      });
    }
    host.on("afterLayout", draw);
    host.on("fieldsChange", draw, { fields: ["progress", "chapterProgress", "page"] });
  }

  // Match against a complete paragraph. Earlier spans occupy their original
  // offsets, so later ^, $, lookarounds and word boundaries keep their meaning.
  // Archive can call beforeLayout several times on the same source DOM.
  // Start with the original text, including replacements, so the same pass
  // computes both the hits and their margins. Leave foreign markup intact.
  function resetRuleDecorations(root) {
    var spans = root.querySelectorAll("[data-cv-hl]");
    for (var i = spans.length - 1; i >= 0; i--) {
      var el = spans[i];
      if (!el.parentNode || !el.getAttribute("data-cv-rule")) continue;
      // The editor matched the entire chapter before paginating it. These
      // fragments may no longer contain either boundary of the expression.
      if (el.closest && el.closest("[data-orange-sample]")) continue;
      var original = el.getAttribute("data-cv-orig");
      var doc = el.ownerDocument || document;
      el.parentNode.replaceChild(doc.createTextNode(original != null ? original : (el.textContent || "")), el);
    }
    var rows = root.querySelectorAll("[data-cv-inset]");
    for (var j = 0; j < rows.length; j++) {
      var row = rows[j];
      if (!row.style || !row.getAttribute("data-cv-inset")) continue;
      if (row.hasAttribute && row.hasAttribute("data-orange-sample")) continue;
      row.style.marginRight = row.getAttribute("data-cv-base-mr") || "";
      if (row.removeAttribute) {
        row.removeAttribute("data-cv-inset");
        row.removeAttribute("data-cv-base-mr");
      } else row.setAttribute("data-cv-inset", "");
    }
  }
  function reserveInlineEnd(row, inset) {
    if (!row || !row.style || !inset) return 0;
    if (!row.getAttribute("data-cv-inset")) row.setAttribute("data-cv-base-mr", row.style.marginRight || "");
    var current = row.style.marginRight || "";
    var mr = Math.max(inset, /em$/.test(current) ? parseFloat(current) || 0 : 0);
    row.setAttribute("data-cv-inset", "1");
    row.style.marginRight = mr + "em";
    return mr;
  }
  // Both the editor and the exported template use these functions. Keep
  // anchor mode (m) separate from whether a rule sees adjacent paragraphs.
  function compileRuleRegex(pattern, multiline) {
    if (!pattern) return null;
    var p = templatePattern(pattern), flags = multiline ? "gm" : "g", head;
    while ((head = p.match(/^\(\?([imsu]+)\)/))) {
      p = p.slice(head[0].length);
      head[1].split("").forEach(function(f) { if (flags.indexOf(f) < 0) flags += f; });
    }
    // A dot must never select just the low surrogate of a supplementary CJK
    // character or emoji. Fall back only for legacy identity escapes.
    if (flags.indexOf("u") < 0) {
      try { return new RegExp(p, flags + "u"); }
      catch (_) { if (/\\[pP]\{/.test(p)) return null; }
    }
    try { return new RegExp(p, flags); } catch (_) { return null; }
  }
  function formatReplacement(tpl, matchArr) {
    function esc(s) {
      return String(s == null ? "" : s).replace(/[&<>"']/g,function(c){
        return c === "&" ? "&amp;" : c === "<" ? "&lt;" : c === ">" ? "&gt;" : c === '"' ? "&quot;" : "&#39;";
      });
    }
    return String(tpl).replace(/\$(?:&|0|\$(\d+)|<([^>]+)>|\{(\d+)\}|(\d+))/g,function(_,p1,name,brace,num) {
      if (name && matchArr.groups) return esc(matchArr.groups[name] || "");
      var idx = p1 != null ? +p1 : brace != null ? +brace : num != null ? +num : 0;
      return esc(idx < matchArr.length ? matchArr[idx] : matchArr[0]);
    });
  }
  function applyParagraphRule(paras, r, re, dark, track) {
    var ordinal = 0, lastId = null, rows = [], breaks = [], gap = dark ? r.nightInset : r.inset;
    var chapter = r.chapter && !r.parity && !r.blockParity;
    var matchCount = 0;
    function record(row, bid) {
      if (!gap) return;
      var mr = reserveInlineEnd(row,gap);
      var state = track && track(bid);
      if (state) state.inset = Math.max(state.inset,mr);
    }
    for (var i = 0; i < paras.length; i++) {
      var el = paras[i];
      if (el.hasAttribute && el.hasAttribute("data-orange-sample")) continue;
      var bid = el.getAttribute && el.getAttribute("data-reader-block");
      var cont = (el.hasAttribute && el.hasAttribute("data-reader-continuation")) || (bid && bid === lastId);
      if (chapter) {
        if (rows.length && !cont) breaks.push(rows.length);
        rows.push(el);
        lastId = bid;
        continue;
      }
      if (!(el.textContent || "").trim()) continue;
      if (!cont || !ordinal) ordinal++;
      lastId = bid;
      if (r.parity && (r.parity === "odd") !== (ordinal % 2 === 1)) {
        if (r.blockParity) el.classList.remove(r.cls);
        continue;
      }
      if (r.blockParity) {
        el.classList.add(r.cls);
        var st = track && track(bid);
        if (st && st.classes.indexOf(r.cls) < 0) st.classes.push(r.cls);
      } else if (re && !(cont && r.replacement)) {
        var hits = applyInlineRegex(el, re, r.cls, r.replacement) || 0;
        if (hits) record(el,bid);
        matchCount += hits;
      }
    }
    if (!chapter || !re || !rows.length) return matchCount;
    // A read-only list of virtual breaks gives the matcher chapter context.
    // Each match is still painted inside its original DOM text nodes. Never
    // move a paragraph or insert a real newline in the pagination source.
    var nodes = [], next = 0, br = {nodeType:1, tagName:"BR"};
    for (var j = 0; j < rows.length; j++) {
      if (j === breaks[next]) { nodes.push(br); next++; }
      nodes.push(rows[j]);
    }
    if (r.terminalBreak) nodes.push(br);
    var group = {nodeType:1,childNodes:nodes,ownerDocument:rows[0].ownerDocument};
    matchCount = applyInlineRegex(group,re,r.cls,r.replacement) || 0;
    if (gap && matchCount) rows.forEach(function(row) {
      if (row.querySelector("." + r.cls)) record(row,row.getAttribute("data-reader-block"));
    });
    return matchCount;
  }
  // MD3 chooses the highest rule index at each character. Keep the
  // original list editable and reverse only consecutive MD3 runs at paint time.
  function paintOrder(rules) {
    var out = [];
    for (var start=0; start<rules.length;) {
      if (!rules[start].lastWins) { out.push(rules[start++]); continue; }
      var end = start+1;
      while (end < rules.length && rules[end].lastWins) end++;
      for (var i=end-1; i>=start; i--) out.push(rules[i]);
      start = end;
    }
    return out;
  }
  function applyInlineRegex(root, re, cls, replacement) {
    if (!root || !re) return;
    if (replacement) replacement = sanitizeReplacementHtml(replacement);
    var doc = root.ownerDocument || document, parts = [], text = "", blocked = [];
    // Merge adjacent sibling TextNodes so split runs never drop HTML replacements.
    var normStack = [root];
    while (normStack.length) {
      var parent = normStack.pop();
      if (!parent || !parent.childNodes || !parent.childNodes.length) continue;
      for (var ni = 0; ni < parent.childNodes.length; ) {
        var child = parent.childNodes[ni];
        if (child.nodeType === 3) {
          while (ni + 1 < parent.childNodes.length && parent.childNodes[ni + 1].nodeType === 3) {
            var nextTxt = parent.childNodes[ni + 1];
            child.nodeValue = (child.nodeValue || "") + (nextTxt.nodeValue || "");
            if (typeof parent.removeChild === "function") parent.removeChild(nextTxt);
            else parent.replaceChild(doc.createDocumentFragment(), nextTxt);
          }
          ni += 1;
        } else {
          if (child.nodeType === 1) {
            var nTag = String(child.tagName || "").toUpperCase();
            if (!(child.getAttribute && child.getAttribute("data-cv-hl")) && !/^(IMG|SVG|SCRIPT|STYLE|BR)$/.test(nTag)) {
              normStack.push(child);
            }
          }
          ni += 1;
        }
      }
    }
    var stack = [root];
    while (stack.length) {
      var cur = stack.pop(), start = text.length;
      if (cur.nodeType === 3 && cur.nodeValue) {
        text += cur.nodeValue;
        parts.push({node:cur, start:start, end:text.length, matches:[]});
      } else if (cur.nodeType === 1) {
        var tag = String(cur.tagName || "").toUpperCase();
        if (cur.getAttribute && cur.getAttribute("data-cv-hl")) {
          var original = cur.getAttribute("data-cv-orig");
          text += original != null ? original : (cur.textContent || "");
          blocked.push([start,text.length]);
        } else if (tag === "BR") text += "\n";
        else if (!/^(IMG|SVG|SCRIPT|STYLE)$/.test(tag)) {
          for (var c=cur.childNodes.length-1; c>=0; c--) stack.push(cur.childNodes[c]);
        }
      }
    }
    if (!parts.length) return;
    var match, hits=0, index=0, obstacle=0;
    re.lastIndex = 0;
    var limit = Math.max(512, Math.min(50000, parts.length * 512));
    while (hits < limit && (match=re.exec(text))) {
      if (!match[0]) {
        if (!re.global || re.lastIndex >= text.length) break;
        re.lastIndex += re.unicode && text.codePointAt(re.lastIndex)>65535 ? 2 : 1;
        continue;
      }
      var left=match.index, right=left+match[0].length;
      while (obstacle<blocked.length && blocked[obstacle][1]<=left) obstacle++;
      // A higher-priority rule already owns the marked characters.
      // Keep unobstructed parts of the match, but never split a substitution.
      if (replacement && obstacle<blocked.length && blocked[obstacle][0]<right) { if (!re.global) break; continue; }
      while (index<parts.length && parts[index].end<=left) index++;
      for (var i=index; i<parts.length && parts[i].start<right; i++) {
        var part=parts[i];
        part.matches.push({a:Math.max(left,part.start), b:Math.min(right,part.end),
          html:replacement && left>=part.start && right<=part.end ? formatReplacement(replacement, match) : null});
      }
      if (i>index) hits++;
      if (!re.global) break;
    }
    parts.forEach(function (part) {
      if (!part.matches.length || !part.node.parentNode) return;
      var frag=doc.createDocumentFragment(), pos=part.start;
      part.matches.forEach(function (hit) {
        if (hit.a>pos) frag.appendChild(doc.createTextNode(text.slice(pos,hit.a)));
        var span=doc.createElement("span");
        span.className=cls;
        span.setAttribute("data-cv-hl","1");
        span.setAttribute("data-cv-rule",cls);
        if (hit.html!=null) {
          span.setAttribute("data-cv-orig",text.slice(hit.a,hit.b));
          span.innerHTML=hit.html;
        } else span.textContent=text.slice(hit.a,hit.b);
        frag.appendChild(span);
        pos=hit.b;
      });
      if (pos<part.end) frag.appendChild(doc.createTextNode(text.slice(pos,part.end)));
      part.node.parentNode.replaceChild(frag,part.node);
    });
    return hits;
  }
  // Translate Java regex tokens only outside character classes. Escaped
  // backslashes are literal, including those in non-regex search strings.
  function templatePattern(pattern) {
    var p=String(pattern || ""), out="", inClass=false;
    for (var i=0;i<p.length;i++) {
      var c=p[i];
      if (c==="\\") {
        var next=p[++i];
        if (next==="Q") {
          var end=p.indexOf("\\E",i+1);
          if (end<0) end=p.length;
          out+=p.slice(i+1,end).replace(/[.*+?^$(){}|[\]\\-]/g,function(x){return x==="-"?"\\x2d":"\\"+x;});
          i=end+1;
        } else if (!inClass && next==="R") out+="(?:\\r\\n|[\\n\\x0b\\f\\r\\x85\\u2028\\u2029])";
        else if (!inClass && next==="A") out+="(?<![\\s\\S])";
        else if (!inClass && (next==="z" || next==="Z")) out+=next==="z"?"(?![\\s\\S])":"(?=(?:\\r\\n|[\\n\\r\\x85\\u2028\\u2029])?(?![\\s\\S]))";
        else if ((next==="p" || next==="P") && p.slice(i+1,i+8)==="{IsHan}") { out+="\\"+next+"{Script=Han}"; i+=7; }
        else if (next==="h") out+=inClass?"\\t\\x20\\u00a0\\u1680\\u2000-\\u200a\\u202f\\u205f\\u3000":"[\\t\\x20\\u00a0\\u1680\\u2000-\\u200a\\u202f\\u205f\\u3000]";
        else out+="\\"+(next || "");
      } else {
        if(c==="[") inClass=true;
        if(c==="]") inClass=false;
        out+=c;
      }
    }
    return out;
  }
  function md3TitleSegments(cfg, warnings) {
    var type = Number(cfg.titleSegType);
    if (![1,2,3].includes(type)) return null;
    var distance = roundedLayoutValue(cfg.titleSegDistance, 4);
    var pattern = String(cfg.titleSegFlag || "");
    if (type === 1) {
      if (distance < 1) return null;
      pattern = "";
    } else {
      if (type === 2) {
        pattern = pattern.split(",").map(function (flag) {
          return flag.trim().replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
        }).filter(Boolean).join("|");
      }
      if (!pattern) return null;
      // Reject Java-only syntax, repeated groups and zero-width delimiters.
      // Keep an ordinary readable title if the expression can't be shared.
      var usable = pattern.length <= 220 && !/\)[+*{]|\\[1-9]/.test(pattern);
      try { usable = usable && !(new RegExp(pattern, "u")).test(""); } catch (_) { usable = false; }
      if (!usable) {
        if (warnings) warnings.push("章节标题分段表达式不适用于模板，已保留完整标题。");
        return null;
      }
    }
    var scale = number(cfg.titleSegScaling, 1);
    var gap = nativeLineRatio * (number(cfg.titleLineSpacingSub, 12) + number(cfg.paragraphSpacing, 0)) / 10;
    return { distance:type === 1 ? distance : 0, pattern:pattern, scale:scale < 0 ? 1 : Math.min(scale,2),
      gap:preciseLayoutValue(Math.max(-1,Math.min(gap,12)),0) };
  }
  // MD3 measures the first row by ascent/descent, but subsequent segments
  // use the full top/bottom font bounds, including for their paragraph gap.
  function nativeHeadingCss(line, gap, bodyLine, size) {
    var ratio = subtitleBoundsRatio / nativeLineRatio;
    var trim = Math.max(0, (bodyLine - nativeLineRatio) * size / 2);
    return "position:relative; padding-bottom:" + preciseLayoutValue(gap, 0) + "em;" +
      "--cv-title-gap:" + preciseLayoutValue(gap, 0) + "em;" +
      "--cv-sub-leading:" + preciseLayoutValue(line * ratio, 1.4) + ";" +
      "--cv-sub-ascent:" + preciseLayoutValue(subtitleBoundsRatio - nativeLineRatio, 0) + ";" +
      "--cv-sub-gap:max(-0.5em,calc(" + preciseLayoutValue(gap * ratio, 0) + "em - " + preciseLayoutValue(trim, 0) + "px));";
  }
  function splitTitleCss(split) {
    return [
      ".reader-chapter-title .cv-title-num { display:block; }",
      ".reader-chapter-title .cv-title-text { display:block; font-size:" + split.scale + "em; line-height:var(--cv-sub-leading,inherit); }",
      ".reader-chapter-title[data-cv-nt] { display:flow-root; padding-bottom:0; }",
      ".reader-chapter-title > .cv-title-num:last-child { padding-bottom:var(--cv-title-gap,0px); }",
      ".reader-chapter-title > .cv-title-text:last-child { margin-bottom:var(--cv-sub-gap,0px); }",
      ".reader-chapter-title > .cv-title-num:not(:last-child), .reader-chapter-title > .cv-title-text:not(:last-child) { margin-bottom:" + split.gap + "em; }"
    ].join("\n");
  }
  function templateTitleSegments(js) {
    var match = /^\s*var CV_TITLE = (\{[^\r\n]{1,1600}\});$/m.exec(js || "");
    if (!match) return null;
    try { return JSON.parse(match[1]); } catch (_) { return null; }
  }
  // This exact function also runs in the editor and the exported Archive
  // template. It operates on text nodes, keeping the source title out of HTML.
  function renderTitleParts(root, split) {
    if (!root || !root.querySelectorAll) return;
    var doc = root.ownerDocument || (typeof document !== "undefined" ? document : null);
    if (!doc) return;
    var separator = null;
    if (split && split.pattern) {
      try { separator = new RegExp(split.pattern, "gu"); } catch (_) { return; }
    }
    var numRe = /^((?:第\s*[0-9０-９一二三四五六七八九十百千万零〇两]+\s*[章节回卷集部篇幕话]|(?:chapter|part)\s+\d+|[0-9]+[、.]))\s*([\s\S]*)$/i;
    var titles = root.querySelectorAll(".reader-chapter-title");
    for (var i = 0; i < titles.length; i++) {
      var el = titles[i];
      if (el.getAttribute && el.getAttribute("data-cv-nt") && el.querySelector && (el.querySelector(".cv-title-num") || el.querySelector(".cv-title-text"))) continue;
      var text = (el.textContent || "").trim();
      if (!text || text.length > 2048) continue;
      var parts = [];
      if (split) {
        text.split(/\r?\n/).forEach(function (line) {
          line = line.trim();
          if (!line) return;
          var last = 0, result, cut = split.distance;
          if (separator) {
            separator.lastIndex = 0;
            while ((result = separator.exec(line)) && result[0].length) {
              var part = line.slice(last, separator.lastIndex).trim();
              if (part) parts.push(part);
              last = separator.lastIndex;
            }
          } else if (cut > 0 && cut < line.length) {
            // Don't split the two UTF-16 units of one supplementary character.
            if (/[\uD800-\uDBFF]/.test(line.charAt(cut - 1))) cut++;
            parts.push(line.slice(0,cut));
            last = cut;
          }
          var rest = line.slice(last).trim();
          if (rest) parts.push(rest);
        });
      } else {
        var m = text.match(numRe);
        parts = m ? [m[1].trim(),m[2].trim()] : ["",text];
      }
      if (!parts.length) continue;
      el.textContent = "";
      parts.forEach(function (part,index) {
        if (!part) return;
        var span = doc.createElement("span");
        span.className = index === 0 ? "cv-title-num" : "cv-title-text";
        span.textContent = part;
        el.appendChild(span);
      });
      if (el.setAttribute) el.setAttribute("data-cv-nt","1");
    }
  }
  // Use the rendered text rectangle, not a negative half-leading offset.
  // Archive verifies every glyph against its inner viewport after pagination.
  // A font's actual descent can put even a normal title outside that box.
  function alignReaderHeading(view) {
    if (!view || !view.clientHeight || !view.querySelector) return;
    var title = view.querySelector(".reader-chapter-title");
    if (!title || !title.offsetHeight || title.hasAttribute("data-cv-aligned")) return;
    var doc = view.ownerDocument, win = doc && doc.defaultView;
    if (!win || !doc.createRange || !win.getComputedStyle) return;
    var bounds = view.getBoundingClientRect(), scale = bounds.height / view.clientHeight;
    if (!(scale > 0)) return;
    var boxes = title.hasAttribute("data-cv-nt") ? title.children : [];
    if (!boxes.length) boxes = [title];
    var range = doc.createRange(), moves = [];
    for (var i = 0; i < boxes.length; ++i) {
      var box = boxes[i], style = win.getComputedStyle(box);
      if (!box.offsetHeight || !box.textContent.trim() || box.style.top) continue;
      // A range on the whole heading also contains the span boxes, which
      // include leading. Use only the first and last text fragments.
      var walker = doc.createTreeWalker(box, 4), node, first, last;
      first = last = null;
      while ((node = walker.nextNode())) {
        if (!node.data.trim()) continue;
        range.selectNodeContents(node);
        var rects = range.getClientRects();
        if (!rects.length) continue;
        first = first || rects[0];
        last = rects[rects.length - 1];
      }
      if (!first || !last) continue;
      var rise = box.classList.contains("cv-title-text") ? parseFloat(style.getPropertyValue("--cv-sub-ascent")) || 0 : 0;
      var target = box.getBoundingClientRect().top + rise * parseFloat(style.fontSize) * scale;
      var delta = Math.min(bounds.bottom - last.bottom, Math.max(bounds.top, target) - first.top);
      if (first.top + delta < bounds.top - 0.4) continue;
      moves.push([box, delta / scale]);
    }
    moves.forEach(function (move) {
      move[0].style.position = "relative";
      move[0].style.top = move[1] + "px";
    });
    title.setAttribute("data-cv-aligned", "1");
  }

  // Distribute only the blank strip that is too small for another row.
  // Archive has already chosen the page breaks. Never move a character
  // across a page boundary or resize images, custom blocks or short pages.
  function justifyReaderRows(view) {
    if (!view || !view.clientHeight || view.hasAttribute("data-cv-justified")) return;
    if (view.querySelector("img,svg,table,figure,pre,video,.cv-block")) return;
    var ps = view.querySelectorAll(".reader-paragraph"), last = ps[ps.length - 1];
    if (!last || !last.textContent.trim() || last.children.length) return;
    var doc = view.ownerDocument, win = doc && doc.defaultView;
    if (!win || !doc.createRange || !win.getComputedStyle) return;
    var area = view.getBoundingClientRect(), scale = area.height / view.clientHeight;
    if (!(scale > 0)) return;
    var bottom = area.bottom - (parseFloat(win.getComputedStyle(view).paddingBottom) || 0) * scale;
    var range = doc.createRange();
    range.selectNodeContents(last);
    function inkBottom() {
      var rects = range.getClientRects();
      return rects.length ? rects[rects.length - 1].bottom : 0;
    }
    var edge = inkBottom(), space = (bottom - edge) / scale;
    var style = win.getComputedStyle(last), height = parseFloat(style.lineHeight), size = parseFloat(style.fontSize);
    if (!edge || !(space > 1 && space < height + size * 1.17)) return;
    var title = view.querySelector(".reader-chapter-title"), parts = [];
    var heads = 0;
    if (title && title.offsetHeight) {
      parts = title.querySelectorAll(".cv-title-text");
      heads = 1 + parts.length;
    }
    var count = heads, previous = [], ends = [], i;
    for (i = 0; i < ps.length; ++i) {
      var p = ps[i], cs = win.getComputedStyle(p);
      if (parseFloat(cs.lineHeight) !== height || cs.position !== "static" || p.style.lineHeight) return;
      var h = p.getBoundingClientRect().height / scale, rows = Math.round(h / height);
      if (rows < 1 || Math.abs(h - rows * height) > Math.max(1, rows * 0.6)) return;
      count += rows;
      ends.push(count - 1);
    }
    var step = (space - 0.75) / (count - 1);
    if (!(step > 0 && step <= height / 3)) return;
    function shift(el, dy, line) {
      previous.push([el,el.style.cssText]);
      el.style.position = "relative";
      el.style.top = dy + "px";
      if (line) el.style.lineHeight = line + "px";
    }
    for (i = 0; i < parts.length; ++i) shift(parts[i],(parseFloat(parts[i].style.top) || 0) + step * (i + 1));
    for (i = 0; i < ps.length; ++i) shift(ps[i],step * (heads - 0.5),height + step);
    var adjusted = inkBottom();
    // Older WebViews round line-height to a physical pixel. A tiny error
    // per row can accumulate to several pixels at the foot of the page.
    var remainder = (bottom - adjusted) / scale - 0.75;
    if (Math.abs(remainder) > 0.25 && Math.abs(remainder) <= count * 0.65) {
      for (i = 0; i < ps.length; ++i) {
        ps[i].style.top = (step * (heads - 0.5) + remainder * ends[i] / (count - 1)) + "px";
      }
      adjusted = inkBottom();
    }
    if (adjusted > bottom + 0.1 || adjusted <= edge) {
      previous.forEach(function (item) { item[0].style.cssText = item[1]; });
      return;
    }
    view.setAttribute("data-cv-justified", "1");
  }
  // Archive clones a paragraph at each page break. Show its top cap on the
  // first fragment and its bottom cap on the last, preserving the side rails.
  function fitSplitFrame(el, cont, next) {
    if (!el.closest || !el.style || typeof getComputedStyle !== "function") return;
    var viewport = el.closest(".reader-template-flow-viewport") || el.closest("[data-reader-flow]");
    if (!viewport) return;
    var excess = el.getBoundingClientRect().bottom - viewport.getBoundingClientRect().bottom;
    if (!cont && !next && excess <= .1) return;
    var style = getComputedStyle(el);
    if (style.borderImageSource && style.borderImageSource !== "none" && (cont || next)) {
      var widths = (style.borderImageWidth || "").match(/(?:[^\s()]+|\([^()]*\))+/g) || [];
      if (widths.length && widths.length <= 4) {
        var right = widths[1] || widths[0], left = widths[3] || right;
        el.style.setProperty("border-image-width",
          [cont ? "0" : widths[0],right,next ? "0" : widths[2] || widths[0],left].join(" "),"important");
      }
    }
    // Pagination measures text ink. Reclaim only padding beyond the slot,
    // without reflowing a word or mutating the unpaginated source.
    if (excess > .1) {
      var bottom = parseFloat(style.paddingBottom) || 0;
      var top = parseFloat(style.paddingTop) || 0;
      el.style.setProperty("padding-bottom",Math.max(0,bottom-excess)+"px","important");
      if (excess > bottom) el.style.setProperty("padding-top",Math.max(0,top-(excess-bottom))+"px","important");
    }
  }
  // The first page has the actual reading column, including the user's
  // padding, font and header. Measure the matching blocks in one layout.
  // Keep the source elements intact so Archive retains its position map.
  function measureFrameBreaks(event, source, rules) {
    if (!event || event.pageIndex !== 0 || event.type === "scroll" || !source || !source.querySelectorAll) return;
    var page = event.page, slot = page && page.querySelector && page.querySelector("[data-reader-flow]");
    if (!slot || !slot.clientWidth || !slot.clientHeight || typeof CSS === "undefined" || !CSS.escape) return;
    var css = getComputedStyle(slot);
    function px(k) { return parseFloat(css[k]) || 0; }
    var width = slot.clientWidth - px("paddingLeft") - px("paddingRight");
    var height = slot.getBoundingClientRect().height - px("paddingTop") - px("paddingBottom") - px("borderTopWidth") - px("borderBottomWidth");
    if (width <= 1 || height <= 1) return;
    var frames = rules.filter(function (r) { return r.blockParity && !r.off; });
    if (!frames.length) return;
    var probe = slot.ownerDocument.createElement("div"), selectors = [];
    probe.setAttribute("aria-hidden","true");
    probe.style.cssText = "position:absolute;visibility:hidden;pointer-events:none;width:" + width + "px";
    var rows = source.querySelectorAll(".reader-paragraph[data-reader-block]");
    for (var i = 0; i < rows.length; i++) {
      var row = rows[i];
      if (frames.some(function (r) { return row.classList.contains(r.cls); })) probe.appendChild(row.cloneNode(true));
    }
    if (!probe.firstChild) return;
    slot.appendChild(probe);
    try {
      for (var node = probe.firstElementChild; node; node = node.nextElementSibling) {
        if (node.getBoundingClientRect().height > height) {
          selectors.push('.cv-page .reader-paragraph[data-reader-block="' + CSS.escape(node.getAttribute('data-reader-block')) + '"]');
        }
      }
    } finally { probe.remove(); }
    if (!selectors.length) return;
    var style = slot.ownerDocument.createElement("style");
    style.textContent = selectors.join(",") + "{page-break-inside:auto!important;break-inside:auto!important;orphans:3!important;widows:3!important}";
    page.appendChild(style);
  }
  function buildTemplateHighlightRuntimeJs(rulesMeta, progress, derived, numberTitle, motion, segments, justify, nativeReader) {
    var runtimeRules = (rulesMeta || []).map(function (r) {
      return {
        cls: r.cls, mode: r.mode || "", off: r.off || undefined,
        name: typeof r.name === "string" ? r.name.slice(0,256) || undefined : undefined,
        sample: typeof r.sample === "string" ? r.sample.slice(0,8192) || undefined : undefined,
        inset: r.inset, nightInset: r.nightInset,
        scope: r.scope,
        titleOnly: Boolean(r.titleOnly),
        parity: r.parity || "",
        blockParity: Boolean(r.blockParity),
        pattern: r.pattern || "",
        multiline: Boolean(r.multiline),
        chapter: r.chapter || undefined, terminalBreak: r.terminalBreak || undefined,
        lastWins: r.lastWins || undefined,
        replacement: sanitizeReplacementHtml(r.replacement)
      };
    });
    var lines = [];
    lines.push("(function () {");
    lines.push("  'use strict';");
    var ruleJson = JSON.stringify(runtimeRules).replace(/[<\u2028\u2029]/g,function (c) {
      return c === "<" ? "\\u003c" : c === "\u2028" ? "\\u2028" : "\\u2029";
    });
    lines.push("  var RULES = " + ruleJson + ";");
    lines.push(paintOrder.toString(), templatePattern.toString(), compileRuleRegex.toString(), sanitizeReplacementHtml.toString(), formatReplacement.toString(), applyInlineRegex.toString(), applyParagraphRule.toString());
    lines.push(resetRuleDecorations.toString(), reserveInlineEnd.toString());
    if (runtimeRules.some(function (r) { return r.blockParity; })) lines.push(fitSplitFrame.toString(),measureFrameBreaks.toString());
    // Archive binds fields per page. A global rewrite would overwrite page numbers.
    lines.push("  if (typeof readerTemplate !== 'undefined' && readerTemplate && typeof readerTemplate.on === 'function') {");
    lines.push("    var cvHooks = Object.create(null);");
    lines.push("    var cvHost = {");
    lines.push("      get source() { return readerTemplate.source; },");
    lines.push("      get pages() { return readerTemplate.pages; },");
    lines.push("      on: function (ev, fn, opts) {");
    lines.push("        if (opts) { readerTemplate.on(ev, fn, opts); return; }");
    lines.push("        if (!cvHooks[ev]) {");
    lines.push("          cvHooks[ev] = [];");
    lines.push("          readerTemplate.on(ev, function (payload) {");
    lines.push("            for (var hi = 0; hi < cvHooks[ev].length; hi += 1) cvHooks[ev][hi](payload);");
    lines.push("          });");
    lines.push("        }");
    lines.push("        cvHooks[ev].push(fn);");
    lines.push("      }");
    lines.push("    };");
    if (derived) lines.push("    (" + bindSlotValues.toString() + ")(cvHost);");
    if (nativeReader) {
      // MD3's automatic header is visible only while the status bar is
      // hidden. Archive reports its own current inset on every layout.
      lines.push("    cvHost.on('beforePage', function (event) {");
      lines.push("      var page = event && event.page;");
      lines.push("      var bar = page && page.querySelector && page.querySelector('[data-cv-auto-header]');");
      lines.push("      if (!bar || typeof getComputedStyle !== 'function') return;");
      lines.push("      var inset = getComputedStyle(bar).getPropertyValue('--reader-safe-top');");
      lines.push("      bar.style.display = parseFloat(inset) > 0 ? 'none' : '';");
      lines.push("    });");
    }
    if (justify || nativeReader) {
      lines.push("    cvHost.on('afterPage', function (event) {");
      lines.push("      if (!event || !event.page || event.type === 'scroll' || !event.page.querySelector) return;");
      if (nativeReader) lines.push("      (" + alignReaderHeading.toString() + ")(event.page.querySelector('.reader-template-flow-viewport'));");
      if (justify) lines.push("      (" + justifyReaderRows.toString() + ")(event.page.querySelector('.reader-template-flow-viewport'));");
      lines.push("    });");
    }
    if (progress) {
      var helpers = motion ? ',' + ProgressSvg.paint.toString() + ',' + ProgressSvg.frame.toString() : '';
      lines.push("    (" + bindProgressBars.toString() + ")(cvHost" + helpers + ");");
    }
    if (numberTitle || segments) {
      if (segments) lines.push("    var CV_TITLE = " + JSON.stringify(segments).replace(/</g,"\\u003c") + ";");
      lines.push("    cvHost.on('beforeLayout', function () { (" + renderTitleParts.toString() +
        ")(readerTemplate.source," + (segments ? "CV_TITLE" : "null") + "); });");
    }
    lines.push("    if (RULES.length) {");
    lines.push("      var compiled = paintOrder(RULES).filter(function (r) { return !r.off; }).map(function (r) {");
    lines.push("        return { meta: r, re: (r.titleOnly || r.blockParity) ? null : compileRuleRegex(r.pattern, r.multiline) };");
    lines.push("      });");
    lines.push("      var hasBlockContinuity = RULES.some(function (r) { return r.blockParity || r.inset || r.nightInset; });");
    if (runtimeRules.some(function (r) { return r.blockParity; })) {
      lines.push("      cvHost.on('beforePage', function (event) { measureFrameBreaks(event, cvHost.source, RULES); });");
    }
    lines.push("      var blockStates = Object.create(null);");
    lines.push("      function removeCls(el, cls) {");
    lines.push("        if (!el || !cls) return;");
    lines.push("        if (el.classList && typeof el.classList.remove === 'function') { el.classList.remove(cls); return; }");
    lines.push("        if (typeof el.className === 'string') el.className = el.className.split(/\\s+/).filter(function (c) { return c && c !== cls; }).join(' ');");
    lines.push("      }");
    lines.push("      function hasAttr(el, name) {");
    lines.push("        if (!el) return false;");
    lines.push("        if (typeof el.hasAttribute === 'function') return el.hasAttribute(name);");
    lines.push("        return Boolean(el.getAttribute && el.getAttribute(name) != null);");
    lines.push("      }");
    lines.push("      // Reset only marks generated on the source, once per pass.");
    lines.push("      function ensureBlockState(bid) {");
    lines.push("        if (!bid) return null;");
    lines.push("        if (!blockStates[bid]) blockStates[bid] = { classes: [], inset: 0 };");
    lines.push("        return blockStates[bid];");
    lines.push("      }");
    lines.push("      cvHost.on('beforeLayout', function () {");
    lines.push("        var src = readerTemplate.source;");
    lines.push("        if (!src || !src.querySelectorAll) return;");
    lines.push("        var titles = src.querySelectorAll('.reader-chapter-title');");
    lines.push("        var paras = src.querySelectorAll('.reader-paragraph');");
    lines.push("        var mode = window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';");
    lines.push("        blockStates = Object.create(null);");
    lines.push("        resetRuleDecorations(src);");
    lines.push("        for (var ci = 0; ci < compiled.length; ci += 1) {");
    lines.push("          var r0 = compiled[ci].meta;");
    lines.push("          if (!r0.mode || r0.mode === mode) continue;");
    lines.push("          if (r0.titleOnly) for (var t0 = 0; t0 < titles.length; t0++) removeCls(titles[t0], r0.cls);");
    lines.push("          if (r0.blockParity) for (var p0 = 0; p0 < paras.length; p0++) removeCls(paras[p0], r0.cls);");
    lines.push("        }");
    lines.push("        for (var ci = 0; ci < compiled.length; ci += 1) {");
    lines.push("          var item = compiled[ci], r = item.meta;");
    lines.push("          if (r.mode && r.mode !== mode) continue;");
    lines.push("          if (r.scope !== 2) {");
    lines.push("            for (var ti = 0; ti < titles.length; ti += 1) {");
    lines.push("              if (r.titleOnly) titles[ti].classList.add(r.cls);");
    lines.push("              else if (item.re) applyInlineRegex(titles[ti], item.re, r.cls, r.replacement);");
    lines.push("            }");
    lines.push("          }");
    lines.push("          if (r.scope !== 1) applyParagraphRule(paras,r,item.re,mode === 'dark',ensureBlockState);");
    lines.push("        }");
    lines.push("      });");
    lines.push("      if (hasBlockContinuity) {");
    lines.push("        cvHost.on('afterLayout', function (event) {");
    lines.push("          var pages = (event && event.pages) || readerTemplate.pages || [];");
    lines.push("          if (!pages.length) return;");
    lines.push("          var blockRuleClasses = RULES.filter(function (r) { return r.blockParity; }).map(function (r) { return r.cls; });");
    lines.push("          var seen = Object.create(null);");
    lines.push("          for (var pg = 0; pg < pages.length; pg += 1) {");
    lines.push("            var page = pages[pg];");
    lines.push("            if (!page || !page.querySelectorAll) continue;");
    lines.push("            var pList = page.querySelectorAll('.reader-paragraph');");
    lines.push("            for (var i = 0; i < pList.length; i += 1) {");
    lines.push("              var el = pList[i];");
    lines.push("              if (!el || !el.classList || typeof el.classList.contains !== 'function' || !el.classList.contains('reader-paragraph')) continue;");
    lines.push("              var bid = el.getAttribute ? el.getAttribute('data-reader-block') : null;");
    lines.push("              if (!bid) continue;");
    lines.push("              var cont = hasAttr(el, 'data-reader-continuation') || hasAttr(el, 'data-split-from');");
    lines.push("              if (!cont) {");
    lines.push("                var activeCls = [];");
    lines.push("                for (var k = 0; k < blockRuleClasses.length; k += 1) {");
    lines.push("                  if (el.classList.contains(blockRuleClasses[k])) activeCls.push(blockRuleClasses[k]);");
    lines.push("                }");
    lines.push("                var curMr = el.style ? (parseFloat(el.style.marginRight) || 0) : 0;");
    lines.push("                seen[bid] = { classes: activeCls, inset: el.getAttribute && el.getAttribute('data-cv-inset') ? curMr : 0 };");
    lines.push("              } else {");
    lines.push("                var ref = blockStates[bid] || seen[bid];");
    lines.push("                if (!ref) continue;");
    lines.push("                for (var j = 0; j < ref.classes.length; j += 1) el.classList.add(ref.classes[j]);");
    lines.push("                if (ref.inset && el.style) el.style.marginRight = Math.max(ref.inset, parseFloat(el.style.marginRight) || 0) + 'em';");
    lines.push("              }");
    lines.push("              var next = hasAttr(el, 'data-split-to');");
    lines.push("              if ((cont || next || i === pList.length - 1) && blockRuleClasses.some(function (cls) { return el.classList.contains(cls); })) {");
    lines.push("                fitSplitFrame(el, cont, next);");
    lines.push("              }");
    lines.push("            }");
    lines.push("          }");
    lines.push("        });");
    lines.push("      }");
    lines.push("    }");
    lines.push("  }");
    lines.push("})();");
    return lines.join("\n");
  }
  // Only the host knows the final per-page index. Preserve its bindings for repagination.
  function bindSlotValues(host) {
    function update(event) {
      (event && event.pages || host.pages || []).forEach(function (page) {
        page.querySelectorAll("[data-cv-value]").forEach(function (node) {
          if (!node.firstElementChild || node.firstElementChild === node.lastElementChild) return;
          var raw = node.firstElementChild.textContent.trim(), key = node.getAttribute("data-cv-value");
          var fraction = raw.match(/^(\d+)\s*[\/／]\s*(\d+)$/), result = "";
          if (key === "time12") result = raw.replace(/^(\d{1,2}):/, function (_, h) { return (Number(h)%12 || 12) + ":"; });
          else if (fraction && +fraction[2]) {
            if (key === "remaining") result = Math.max(0, fraction[2]-fraction[1]);
            if (key === "percent") result = Math.min(100, Math.round(1000*fraction[1]/fraction[2])/10) + "%";
            if (key === "chapterNumber") result = fraction[1];
          }
          if (node.lastElementChild.textContent !== String(result)) node.lastElementChild.textContent = result;
        });
      });
    }
    host.on("afterLayout", update);
    host.on("fieldsChange", update, {fields:["chapterProgress","time","page"]});
  }
  async function assetDigest(bytes) {
    if (typeof crypto !== "undefined" && crypto.subtle) {
      var digest = await crypto.subtle.digest("SHA-256", bytes);
      return Array.from(new Uint8Array(digest), function (b) { return b.toString(16).padStart(2, "0"); }).join("");
    }
    return sha256Hex(bytes).toLowerCase();
  }
  // Archive displays only local PNGs. Never copy input markup into page HTML or JS.
  // Only inspect the selected reader's overlays. App themes also contain
  // unrelated SVG icons and dormant reader profiles.
  function readerProgressLayers(layout, schema) {
    var items = parseNested(layout.pageOverlays != null ? layout.pageOverlays : schema.pageOverlays);
    var result = [];
    if (!Array.isArray(items)) return result;
    items.forEach(function (raw) {
      var item = parseNested(raw);
      if (!item || item.enabled === false || item.visible === false || item.showOn === "never") return;
      var text = Object.values(item).find(function (v) {
        return typeof v === "string" && /<svg\b/.test(v) && /\bdata-progress\s*=/.test(v);
      });
      if (text) result.push({text:text, item:item});
    });
    return result;
  }
  function progressPosition(item, aspect) {
    var box = parseNested(item.box) || {};
    function length(axis, fallback, min) {
      var raw = box[axis+"Percent"];
      var px = /^(dp|px)$/.test(box[axis+"Unit"]);
      return raw == null ? fallback : Math.max(min,Math.min(px ? 4096 : 200,number(raw,0))) + (px ? "px" : "%");
    }
    function offset(axis, anchor, end) {
      var center = anchor === "center" || anchor === "middle";
      var edge = anchor === end ? end : axis === "x" ? "left" : "top";
      var value = length(axis,"0%",-200);
      return edge+":"+(center ? "calc(50% + "+value+")" : value)+";";
    }
    var width = length("width",box.heightPercent == null ? "70%" : "auto",0);
    var height = length("height","auto",0);
    return "position:absolute;"+offset("x",box.anchorX,"right")+offset("y",box.anchorY,"bottom")+
      "transform:translate("+(box.anchorX === "center" ? "-50%" : "0")+","+(/^(center|middle)$/.test(box.anchorY) ? "-50%" : "0")+");"+
      "width:"+width+";height:"+height+";aspect-ratio:"+aspect+";opacity:"+Math.max(0,Math.min(1,number(item.opacity,1)))+";";
  }
  async function progressArtwork(text, day, night, register) {
    if (typeof ProgressSvg === "undefined" || typeof DOMParser === "undefined")
      throw new Error("请使用离线 HTML 转换 SVG 进度条。");
    var parsed = ProgressSvg.parse(text);
    var motion = parsed.dynamic ? ProgressSvg.motion(parsed) : "";
    var source = motion ? ProgressSvg.frame(parsed.svg, 50, "currentColor", new Date()) : parsed.svg;
    var root = new DOMParser().parseFromString(source, "image/svg+xml").documentElement;
    var active = motion ? root : root.querySelector("[data-progress]");
    if (!active || root.localName !== "svg") throw new Error("进度条缺少有效的 SVG 进度图层。");
    var direction = active.getAttribute("data-progress-dir") || "ltr";
    var labelHtml = "";
    var box = root.getAttribute("viewBox").trim().split(/[\s,]+/).map(Number);
    root.querySelectorAll("text").forEach(function (node) {
      if (node.textContent.trim() !== (parsed.scope === "book" ? "{bookPercent}" : "{chapterPercent}")) return;
      var track = active.querySelector('rect[width]');
      var dims = [box[2],box[3],number(node.getAttribute("x"),0)-box[0],number(node.getAttribute("y"),0)-box[1],
        number(node.getAttribute("font-size") || 12,12),direction==="ltr" && track ? number(track.getAttribute("width"),0) : 0];
      var anchor = node.getAttribute("text-anchor");
      var shift = anchor==="end" ? -100 : anchor==="middle" ? -50 : 0;
      var fill = readerCssColor(node.getAttribute("fill"),"currentColor");
      var alpha = number(node.getAttribute("fill-opacity") || 1,1);
      labelHtml = '<span class="cv-progress-label" data-cv-box="'+dims.join(" ")+'" style="visibility:visible;line-height:1;white-space:nowrap;color:'+fill+';opacity:'+alpha+';transform:translate('+shift+'%,-80%)"></span>';
      node.remove();
    });
    var vertical = direction === "ttb" || direction === "btt";
    var factor = 1200 / Math.max(parsed.width, parsed.height);
    var w = Math.max(1, Math.round(parsed.width * factor)), h = Math.max(1, Math.round(parsed.height * factor));
    root.setAttribute("width", w); root.setAttribute("height", h);
    async function layer(style, muted) {
      var svg = root.cloneNode(true);
      svg.setAttribute("color", style.headerColor || style.barColor || style.accentColor || style.textColor || "#555555");
      if (muted) {
        var hasBase = Array.from(svg.children).some(function (node) {
          return !/^(defs|title|desc)$/.test(node.localName) && !node.hasAttribute("data-progress") && !node.querySelector("[data-progress]");
        });
        svg.querySelectorAll("[data-progress]").forEach(function (node) {
          if (hasBase) node.remove(); else node.setAttribute("opacity", "0.22");
        });
      }
      var url = URL.createObjectURL(new Blob([new XMLSerializer().serializeToString(svg)], {type:"image/svg+xml"}));
      try {
        var img = new Image();
        img.src = url;
        await img.decode();
        var canvas = document.createElement("canvas");
        canvas.width = w; canvas.height = h;
        canvas.getContext("2d").drawImage(img,0,0,w,h);
        var blob = await new Promise(function (done) { canvas.toBlob(done,"image/png"); });
        if (!blob) throw new Error("进度条图片生成失败。");
        return await register(new Uint8Array(await blob.arrayBuffer()), "progress.png");
      } finally { URL.revokeObjectURL(url); }
    }
    async function palette(style) {
      if (motion) {
        var fallback = await layer(style,false);
        return "color:" + readerCssColor(style.headerColor || style.textColor, "#555555") + ";--cv-dim:var(--" + fallback + ");--cv-lit:none;";
      }
      return "--cv-dim:var(--" + await layer(style,true) + ");--cv-lit:var(--" + await layer(style,false) + ");";
    }
    var light = await palette(day);
    return {motion:motion,vertical:vertical, direction:direction, field:parsed.scope === "book" ? "progress" : "page",
      invert:/^(true|1)$/i.test(active.getAttribute("data-progress-invert") || ""),
      labelHtml:labelHtml, aspect:parsed.width/parsed.height, light:light, dark:night ? await palette(night) : light};
  }
  // Some older Archive WebViews keep reporting light even when the app is
  // dark. A pinned copy still contains both designs so it can be edited again.
  var fixedCssQuery = /@media (?:not )?all\/\*orange:(media\s*\(\s*prefers-color-scheme\s*:\s*(?:light|dark)\s*\))\*\//gi;
  var schemeCssToken = /\/\*[\s\S]*?\*\/|"(?:\\[\s\S]|[^"\\])*"|'(?:\\[\s\S]|[^'\\])*'|@media\s*\(\s*prefers-color-scheme\s*:\s*(light|dark)\s*\)(?=\s*\{)/gi;
  // Keep custom component scripts untouched. Only specialize Orange's own
  // generated checks, including mode-specific highlights before pagination.
  var generatedDarkChecks = [
    "var mode = window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';",
    'function caDarkNow(){try{return !!(window.matchMedia&&window.matchMedia("(prefers-color-scheme: dark)").matches);}catch(e){return false;}}'
  ];
  function pinnedCheck(index, dark) {
    return index === 0 ? "var mode = /*orange:scheme*/'" + (dark ? "dark" : "light") + "';" :
      "function caDarkNow(){return /*orange:scheme*/" + dark + ";}";
  }
  function applyTemplateScheme(tpl, scheme) {
    if (!tpl || (scheme !== "light" && scheme !== "dark")) return tpl;
    var css = String(tpl.css || "").replace(schemeCssToken, function (text, mode) {
      if (!mode) return text;
      return "@media " + (mode.toLowerCase() === scheme ? "all" : "not all") + "/*orange:" + text.slice(1) + "*/";
    });
    if (css === tpl.css) return tpl;
    var result = Object.assign({}, tpl, { css: css, name: tpl.name + (scheme === "dark" ? " · 夜间" : " · 日间") });
    if (tpl.id) result.id = makeId();
    if (tpl.javascript) generatedDarkChecks.forEach(function (check, i) {
      result.javascript = result.javascript.split(check).join(pinnedCheck(i, scheme === "dark"));
    });
    return result;
  }
  function restoreTemplateScheme(tpl) {
    if (!tpl || !tpl.css || !tpl.css.includes("/*orange:media")) return tpl;
    var css = tpl.css.replace(fixedCssQuery, "@$1");
    if (css === tpl.css) return tpl;
    var result = Object.assign({}, tpl, { css: css, name: String(tpl.name || "").replace(/ · (?:日间|夜间)$/, "") });
    if (tpl.javascript) generatedDarkChecks.forEach(function (check, i) {
      result.javascript = result.javascript.split(pinnedCheck(i, true)).join(check).split(pinnedCheck(i, false)).join(check);
    });
    return result;
  }

  function fragmentFrameCss(vars, sides, direct) {
    var T = sides[0], R = sides[1], B = sides[2], L = sides[3];
    var em = function (value) { return value + "em"; };
    function capPair(a, b) {
      if (a <= 0 && b <= 0) return ["0em", "0em"];
      if (a <= 0) return ["0em", "min(" + em(b) + ", 100%)"];
      if (b <= 0) return ["min(" + em(a) + ", 100%)", "0em"];
      var pctA = Math.round(10000 * a / (a + b)) / 100;
      var pctB = Math.round((100 - pctA) * 100) / 100;
      return ["min(" + em(a) + ", " + pctA + "%)", "min(" + em(b) + ", " + pctB + "%)"];
    }
    var hCaps = capPair(L, R), wL = hCaps[0], wR = hCaps[1];
    var vCaps = capPair(T, B), hT = vCaps[0], hB = vCaps[1];
    // Let the centre run half a CSS pixel beneath each cap. Android
    // rounds layer placement and dimensions separately at fractional dp.
    var joint = !T && !B;
    var origin = joint && L ? "calc(" + em(L) + " - .5px)" : em(L);
    var overlap = joint ? (L ? .5 : 0) + (R ? .5 : 0) : 0;
    var across = "max(0px, calc(100% - " + (Math.round((L + R) * 1000) / 1000) + "em + " + overlap + "px))";
    var down = joint ? "100%" : "max(0px, calc(100% - " + (Math.round((T + B) * 1000) / 1000) + "em))";
    // CSS background-image paints front to back: edges & corners stay above the center fill,
    // and opposite corners clamp proportionally so short phrases never overlap caps.
    var layers = [
      ["tc", em(L) + " 0em", across + " " + em(T)],
      ["bc", em(L) + " 100%", across + " " + em(B)],
      ["cl", "0em " + em(T), wL + " " + down],
      ["cr", "100% " + em(T), wR + " " + down],
      ["tl", "0em 0em", wL + " " + hT],
      ["tr", "100% 0em", wR + " " + hT],
      ["bl", "0em 100%", wL + " " + hB],
      ["br", "100% 100%", wR + " " + hB],
      ["cc", origin + " " + em(T), across + " " + down]
    ].filter(function (layer) { return Boolean(vars[layer[0]]); });
    if (!layers.length) return "";
    var suffix=direct ? " !important" : "";
    function list(i) { return layers.map(function (layer) { return layer[i]; }).join(", ") + suffix; }
    return "background-image: " + layers.map(function (layer) {
      var ref = vars[layer[0]];
      return direct ? 'url("' + ref + '")' : "var(--" + ref + ")";
    }).join(", ") + suffix + "; background-position: " + list(1) +
      "; background-size: " + list(2) + "; background-repeat: no-repeat" + suffix;
  }

  // Keep authoring geometry next to the image in each media rule. Both the
  // guide and the optional content box use source pixels in TRBL order.
  // The CSS renderer ignores the property. Importers need not infer the
  // original one-pixel seam from the rendered, rounded em widths.
  function editableFrameCss(css, info, baseVar) {
    if (!css || !baseVar || !info || !info.imgW || !info.imgH) return css;
    function edges(b) {
      var a=nineSliceRegions(info.imgW,info.imgH,b).cc;
      return [a[1],info.imgW-a[2],info.imgH-a[3],a[0]];
    }
    var card = /(?:^|;)\s*(?:border-image-slice:|display:\s*block\b)/.test(css) && css.indexOf("__CV_FRAME9_")<0;
    var data = [info.imgW,info.imgH,info.rawScale || 1,card ? 1 : 0].concat(edges(info));
    if (info.content) data=data.concat(edges(info.content));
    return css + "; --orange-frame-source:var(--" + baseVar + "); --orange-frame-box:" + data.join(" ");
  }

  async function buildArchiveTemplateZip(spec, options) {
    var name = safeName(spec.name || "Archive 转换模板");
    if (options && options.progressSvg && options.progressName) name = safeName(name + " · " + options.progressName);
    var warnings = Array.isArray(spec.warnings) ? spec.warnings : [];
    var imageRecords = [];
    var imageVarByHash = Object.create(null);
    // Archive requires IEND at EOF. Some image editors append a binary
    // trailer, others start it with "streamdata". Preserve either verbatim
    // as a private ancillary chunk without re-encoding the image.
    function normalizeEditorPng(bytes) {
      if (bytes.length < 45 || bytes[0] !== 137 || bytes[1] !== 80 || bytes[2] !== 78 || bytes[3] !== 71) return bytes;
      var end = pngEnd(bytes, 0);
      if (end < 12 || end === bytes.length) return bytes;
      var pos = end - 12;
      var view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
      if (view.getUint32(pos) !== 0 || view.getUint32(pos + 8) !== 0xae426082) return bytes;
      var meta = pngChunk("orAn", bytes.subarray(end));
      var result = new Uint8Array(bytes.length + 12);
      result.set(bytes.subarray(0, pos));
      result.set(meta, pos);
      result.set(bytes.subarray(pos, end), pos + meta.length);
      return result;
    }
    async function registerTemplateImage(bytes, extHint, pinnedName) {
      if (!bytes || !bytes.length) return "";
      bytes = normalizeEditorPng(bytes);
      var hash = await assetDigest(bytes);
      if (pinnedName && imageRecords.some(function (rec) { return rec.varName === pinnedName; })) return pinnedName;
      if (!pinnedName && imageVarByHash[hash]) return imageVarByHash[hash];
      var ext = detectImageExtension(bytes, extHint || "img.png");
      if (/^\s*(?:<\?xml[\s\S]{0,120})?<svg[\s>]/i.test(decoder.decode(bytes.subarray(0, Math.min(256, bytes.length))))) {
        ext = "svg";
      } else if (ext === "img") {
        ext = "png";
      }
      var varName = pinnedName || ("cv-img-" + hash);
      if (!pinnedName) imageVarByHash[hash] = varName;
      // Reader assets are stored separately. Keep source pixels and reuse the content ID.
      imageRecords.push({ varName: varName, bytes: bytes, ext: ext, id: hash });
      return varName;
    }
    var fragmentPieceCache = Object.create(null), fragmentGroups = 0;
    async function registerFragmentPieces(bytes, extHint, info, baseVar) {
      if (!bytes || !info || !baseVar) return null;
      var cacheKey = baseVar + "|" + [info.imgW, info.imgH, info.npLeft, info.npTop, info.npRight, info.npBottom].concat(info.stripCaps || []).join(",");
      if (Object.prototype.hasOwnProperty.call(fragmentPieceCache, cacheKey)) return fragmentPieceCache[cacheKey];
      var raster = await sliceTemplateImage(bytes, extHint, info), vars = null;
      if (raster) {
        vars = {};
        var codes = Object.keys(raster);
        // One source image may be reused with different frames. Give each
        // slice geometry its own variables instead of returning the first
        // geometry's pixels just because the pinned names collide.
        var group = "g" + (fragmentGroups++);
        for (var ci = 0; ci < codes.length; ci += 1) {
          var code = codes[ci];
          vars[code] = await registerTemplateImage(raster[code], "frame_" + code + ".png", baseVar + "-" + group + "-" + code);
        }
      }
      fragmentPieceCache[cacheKey] = vars;
      return vars;
    }

    async function expandFragmentFrames(css, bytes, extHint, info, baseVar) {
      css = editableFrameCss(css, info, baseVar);
      if (!css || css.indexOf("__CV_FRAME9_") < 0) return css;
      // Keep one-pixel seams intact when deriving lossless nine-slice tiles.
      if (info && /__CV_FRAME9_0_[0-9.]+_0_/.test(css)) info = Object.assign({}, info, {npTop:0, npBottom:0});
      var vars = await registerFragmentPieces(bytes, extHint, info, baseVar);
      return css.replace(/;?\s*__CV_FRAME9_([0-9.]+)_([0-9.]+)_([0-9.]+)_([0-9.]+)__/g, function (marker, top, right, bottom, left) {
        var fragments = vars ? fragmentFrameCss(vars, [Number(top), Number(right), Number(bottom), Number(left)]) : "";
        if (!fragments) {
          // Unknown raster formats retain the old whole-image fallback.
          fragments = "background-image: var(--" + baseVar + "); background-repeat: no-repeat; background-position: center; background-size: 100% 100%";
        }
        return "; " + fragments;
      });
    }

    var dayBgVar = spec.day && spec.day.bgImage ? await registerTemplateImage(spec.day.bgImage, "day_bg.png") : "";
    var nightBgVar = spec.night && spec.night.bgImage ? await registerTemplateImage(spec.night.bgImage, "night_bg.png") : "";
    var titleHeadVar = spec.titleHeadImage ? await registerTemplateImage(spec.titleHeadImage, "title_head.png") : "";
    var dayTitleBgVar = spec.dayTitleBgBytes ? await registerTemplateImage(spec.dayTitleBgBytes, "title_bg.png") : "";
    var nightTitleBgVar = spec.nightTitleBgBytes ? await registerTemplateImage(spec.nightTitleBgBytes, "title_bg_night.png") : "";
    var dayTitleStyleCss = spec.dayTitleBuildCss ? spec.dayTitleBuildCss(dayTitleBgVar) : (spec.dayTitleStyleCss || "");
    var nightTitleStyleCss = spec.nightTitleBuildCss ? spec.nightTitleBuildCss(nightTitleBgVar) : (spec.nightTitleStyleCss || "");

    var ruleCssDay = [], ruleCssLightOnly = [];
    var ruleCssNight = [];
    var rulesMeta = [];
    var hlRules = spec.highlightRules || [];
    for (var hi = 0; hi < hlRules.length; hi += 1) {
      var hr = hlRules[hi];
      var expression = templatePattern(hr.pattern);
      if (expression && !hr.titleOnly && !hr.blockParity) {
        var bodyPattern=expression.replace(/^(?:\(\?[imsu]+\))+/,"");
        try {
          new RegExp(bodyPattern,/\\[pP]\{/.test(bodyPattern) || /^\(\?[ims]*u/.test(expression) ? "u" : "");
        } catch (err) {
          warnings.push("高亮规则 " + (hi+1) + " 的正则与模板不兼容，原表达式已保留并停用。");
          hr.off = true;
          expression = String(hr.pattern || "");
        }
      }
      var cls = "cv-hl-" + hi;
      var dayVar = hr.dayImageBytes ? await registerTemplateImage(hr.dayImageBytes, hr.dayImageExt || "hl.png") : "";
      var nightVar = hr.nightImageBytes ? await registerTemplateImage(hr.nightImageBytes, hr.nightImageExt || "hl.png") : "";
      var dayCssBody = hr.dayBuildCss ? hr.dayBuildCss(dayVar) : (hr.dayCss || "");
      var nightCssBody = hr.nightBuildCss ? hr.nightBuildCss(nightVar) : (hr.nightCss || "");
      if (dayCssBody) dayCssBody = await expandFragmentFrames(dayCssBody, hr.dayImageBytes, hr.dayImageExt, hr.daySlice, dayVar);
      if (nightCssBody) nightCssBody = await expandFragmentFrames(nightCssBody, hr.nightImageBytes, hr.nightImageExt, hr.nightSlice, nightVar);
      // Keep ordinary cards together. The runtime relaxes this only for
      // frames measured taller than the actual reading column.
      if (hr.blockParity && /(?:background|border)(?:-|\s*:)/i.test(dayCssBody+";"+nightCssBody)) {
        ruleCssDay.push(".cv-page .reader-paragraph."+cls+" { page-break-inside:avoid; break-inside:avoid; }");
      }
      // A floated initial in a centered chapter would detach from its text.
      function initialOverrides(body) {
        if (!/float: (left|right)/.test(body)) return "";
        var indent = hr.scope !== 1 && /^\^/.test(hr.pattern) ?
          ".cv-page .reader-paragraph:has(> ." + cls + ":first-child) {text-indent:0;}" : "";
        if (hr.scope === 0) {
          return indent + ".cv-page .reader-chapter-title ." + cls + " {float:none; vertical-align:baseline; margin:0; line-height:1;}";
        }
        return indent;
      }
      // Separate media blocks keep day-only properties out of the night cascade.
      if (!hr.mode && dayCssBody && dayCssBody === nightCssBody) {
        ruleCssDay.push(".cv-page ." + cls + " { " + dayCssBody + " }" + initialOverrides(dayCssBody));
      } else {
        if (hr.mode !== "dark" && dayCssBody) ruleCssLightOnly.push(".cv-page ." + cls + " { " + dayCssBody + " }" + initialOverrides(dayCssBody));
        if (hr.mode !== "light" && nightCssBody) ruleCssNight.push(".cv-page ." + cls + " { " + nightCssBody + " }" + initialOverrides(nightCssBody));
      }
      var daySubCss = hr.dayExtraCss ? hr.dayExtraCss(cls).join("\n") : "";
      var nightSubCss = hr.nightExtraCss ? hr.nightExtraCss(cls).join("\n") : "";
      if (!hr.mode && daySubCss && daySubCss === nightSubCss) {
        ruleCssDay.push(daySubCss);
      } else {
        if (hr.mode !== "dark" && daySubCss) ruleCssLightOnly.push(daySubCss);
        if (hr.mode !== "light" && nightSubCss) ruleCssNight.push(nightSubCss);
      }
      rulesMeta.push({
        cls: cls, mode: hr.mode || "", off: hr.off || undefined,
        name: hr.name, sample: hr.sample,
        inset: hr.inset || 0, nightInset: hr.nightInset || 0,
        scope: Number(hr.scope) || 0,
        titleOnly: Boolean(hr.titleOnly),
        parity: hr.parity || "",
        blockParity: Boolean(hr.blockParity),
        pattern: expression,
        multiline: Boolean(hr.multiline),
        chapter:hr.chapter, terminalBreak:hr.terminalBreak, lastWins:hr.lastWins,
        replacement: hr.replacement || ""
      });
    }

    var artwork = options && options.progressSvg ? await progressArtwork(options.progressSvg, spec.day || {}, spec.night, registerTemplateImage) : null;
    var embedded = [];
    if (!artwork && spec.progressLayers) {
      for (var modeIndex=0; modeIndex<2; modeIndex++) {
        var style = modeIndex ? spec.night : spec.day;
        var layers = spec.progressLayers[modeIndex];
        for (var layer of layers) {
          var item = layer.item;
          var color = item.colorMode === "followText" ? style.textColor :
            item.colorMode === "followStatusBar" ? style.headerColor : readerCssColor(item.color,style.headerColor);
          try {
            var art = await progressArtwork(layer.text, Object.assign({},style,{headerColor:color}), null, registerTemplateImage);
            embedded.push({art:art,item:item,night:!!modeIndex});
          } catch (e) {
            warnings.push((modeIndex ? "夜间" : "日间")+"内嵌进度图未导出："+e.message);
          }
        }
      }
    }
    var totalRawImageBytes = 0;
    // Archive intercepts this origin locally. Keep binary assets out of the
    // template string, which the reader copies on every page.
    var imageVars = [], imageAssets = [], imageIds = new Set(), inlineBytes = 0;
    var output = new JSZip();
    for (var vi = 0; vi < imageRecords.length; vi += 1) {
      var vRec = imageRecords[vi], data = vRec.bytes, format = vRec.ext;
      totalRawImageBytes += data.length;
      var dim = imageDimensions(data, format, 0), url;
      if (format === "svg" || !dim.width || !dim.height) {
        inlineBytes += data.length;
        if (inlineBytes > 98304 || (format !== "svg" && data.length > 24576)) throw new Error("模板含过大的矢量图或无法识别尺寸的图片，请转为 PNG。");
        url = "data:" + imageMime(format) + ";base64," + bytesToBase64(data);
      } else {
        var id = vRec.id;
        if (!imageIds.has(id)) {
          // ReaderAssetFormat and Orange's ReaderImageInspector limit each
          // decoded file. The archive streams independent day/night assets.
          if (dim.width > 32768 || dim.height > 32768 || dim.width * dim.height > 40000000) {
            throw new Error("模板单张图片超过 4000 万像素或长边超过 32768 像素，请缩小这张图片后重试。");
          }
          imageIds.add(id);
          output.file("readerAssets/files/" + id, data, { compression: "STORE" });
          imageAssets.push({ id: id, name: vRec.varName + "." + format, kind: "image", extension: format,
            mimeType: imageMime(format), size: data.length, width: dim.width, height: dim.height });
        }
        url = "https://reader-assets.epub.local/" + id;
      }
      imageVars.push("--" + vRec.varName + ': url("' + url + '")');
    }

    var fontAssets = [];
    var fontLibAssets = [];
    var fonts = spec.fonts || [];
    var fontIds = [];
    for (var fi = 0; fi < fonts.length; fi += 1) {
      var font = fonts[fi];
      if (!font || !font.bytes || !font.bytes.length) continue;
      var fontHash = await assetDigest(font.bytes);
      if (fontIds.indexOf(fontHash) >= 0) continue;
      fontIds.push(fontHash);
      var fExt = String(font.ext || "ttf").toLowerCase();
      var fMime = ({ ttf: "font/ttf", otf: "font/otf", woff: "font/woff", woff2: "font/woff2", ttc: "font/collection" })[fExt] || "font/ttf";
      var fName = String(font.name || ("font_" + (fontIds.length))).trim();
      output.file("readerAssets/files/" + fontHash, font.bytes);
      fontAssets.push({ id: fontHash, name: fName, ext: fExt, mime: fMime });
      fontLibAssets.push({ size: font.bytes.length, width: 0, height: 0, extension: fExt, kind: "font", mimeType: fMime, id: fontHash, name: fName });
    }
    fontLibAssets = fontLibAssets.concat(imageAssets);
    var resourceBytes = fontLibAssets.reduce(function (sum, item) { return sum + item.size; }, 0);
    if (fontLibAssets.length > 128 || resourceBytes > 62 * 1048576) throw new Error("模板素材超出容量，请减少图片或字体。");
    if (fontLibAssets.length) {
      output.file("readerAssets/library.json", jsonText({ assets: fontLibAssets, folders: [], version: 1 }));
    }

    var mainFontFamily = spec.mainFontId ? '"legado-resource-' + spec.mainFontId + '", "Noto Serif CJK SC", "Songti SC", serif' : spec.nativeReader ? "system-ui, sans-serif" : '"Noto Serif CJK SC", "Source Han Serif SC", "Songti SC", serif';
    var titleFontFamily = spec.titleFontId ? '"legado-resource-' + spec.titleFontId + '", ' + mainFontFamily : mainFontFamily;

    var day = spec.day || {};
    var night = spec.night || day;
    var header = spec.header || { visible: false, left: 0, middle: 0, right: 0, top: 0, bottom: 0, leftPad: 16, rightPad: 16, size: 12 };
    var footer = spec.footer || { visible: true, left: 0, middle: 0, right: 5, top: 0, bottom: 0, leftPad: 16, rightPad: 16, size: 12 };

    function field(name) {
      return '<span data-reader-field="' + name + '"></span>';
    }
    function slotContent(slot, progressTrack) {
      var type = slot.type;
      var vars = {book:"bookName", chapter:"chapterTitle", time:"time", battery:"battery", batteryNumber:"batteryPercentage",
        page:"pageIndex", total:"pageCount", chapterTotal:"chapterCount", bookPercent:"progress"};
      var builtins = {chapterName:"chapterTitle", time:"time", battery:"battery", batteryPercentage:"batteryPercentage",
        pageInChapter:"page", totalProgress:"progress", pageInBookPercent:"progress", bookName:"bookName", chapterRatio:"chapterProgress"};
      function calculated(key) {
        var source = key === "chapterNumber" ? "chapterProgress" : key === "time12" ? "time" : "page";
        return '<span data-cv-value="' + key + '">' + field(source) + '<span></span></span>';
      }
      function progress(html) {
        return progressTrack ? '<span class="cv-progress">' + html + '</span>' : html;
      }
      function escapeText(text) {
        return text.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
      }
      if (type === "custom") {
        var text = String(slot.text || "").replace(/\{(batteryNumber|bookPercent|percent)\}[%％]/g,"{$1}");
        text = text.replace(/\{(?:bookPage|FullPageIndex)\}\s*\/\s*\{(?:bookTotal|FullPageSize)\}/g, "{bookPercent}");
        text = text.replace(/\{chapterNumber\}\/\{chapterTotal\}/g, "{chapterRatio}").replace(/\{page\}\/\{total\}/g, "{pageRatio}");
        return escapeText(text).replace(slotToken, function (literal, key) {
          if (key === "chapterRatio") return field("chapterProgress");
          if (key === "pageRatio") return field("page");
          key = redTokens[key] || key;
          if (Object.prototype.hasOwnProperty.call(vars,key)) return field(vars[key]);
          if (/^(remaining|percent|chapterNumber|time12)$/.test(key)) return calculated(key);
          if (key === "bookPage" || key === "bookTotal") return field("progress");
          return literal;
        });
      }
      if (type === "batteryAndTime" || type === "timeAndBattery" || type === "batteryAndTimePercentage")
        return field("time") + " " + field(type === "batteryAndTimePercentage" ? "batteryPercentage" : "battery");
      if (type === "pageInBook" || type === "pageInBookWithPercent") return progress(field("progress"));
      if (type === "pageInBookWithRemainingInChapter") return field("progress") + " 余" + calculated("remaining") + "页";
      if (type === "pageInChapterPercent") return progress(calculated("percent"));
      if (type === "pageInChapterWithPercent") return field("page") + " " + calculated("percent");
      if (type === "pageAndTotal") return field("page") + " " + field("progress");
      if (!Object.prototype.hasOwnProperty.call(builtins, type)) return "";
      return builtins[type] === "progress" ? progress(field("progress")) : field(builtins[type]);
    }
    function barRow(barCls, cfg, mode) {
      if (cfg && !cfg.visible && cfg.artSpace) {
        return '<div aria-hidden="true" data-reader-text-ignore class="cv-art-space' + mode +
          '" style="flex:0 0 min(' + Math.min(25,cfg.artSpace/8) + 'vh,' + cfg.artSpace*1.25 + 'px)"></div>';
      }
      if (!cfg || !cfg.visible) return "";
      var parts = (cfg.slots || []).map(function (slot) { return slotContent(slot, !artwork && !embedded.length && cfg.progressTrack); });
      if ((cfg.slots || []).some(function (s) { return /^pageInBook(?!Percent)/.test(s.type) || (s.type === "custom" && /\{book(Page|Total)\}/.test(s.text)); })) {
        var note = "Archive 模板没有全书总页数，全书页码已替换为全书进度。";
        if (warnings.indexOf(note) < 0) warnings.push(note);
      }
      var single = parts.filter(Boolean).length === 1;
      var slots = parts.map(function (html) {
        var attr = single ? (html ? ' style="flex:1 1 100%"' : ' style="flex:0 0 0"') : "";
        return '<span class="cv-slot"' + attr + '>' + html + '</span>';
      }).join("");
      var auto = cfg.autoHeader ? " data-cv-auto-header" : "";
      return '  <div class="' + barCls + mode + '"' + auto + ' data-reader-text-ignore>' + slots + "</div>\n";
    }
    function renderBarHtml(barCls, cfg) {
      if (!cfg.night) return barRow(barCls, cfg, "");
      return barRow(barCls, cfg, " cv-day-bar") + barRow(barCls, cfg.night, " cv-night-bar");
    }
    var headerHtml = renderBarHtml("cv-header", header);
    function motionAttr(art) {
      return art.motion ? ' data-op-motion="' + art.motion + '"' : '';
    }
    if (artwork) headerHtml += '<div class="cv-progress cv-art-progress" data-reader-text-ignore' + motionAttr(artwork) + '>' + field(artwork.field) + artwork.labelHtml + '</div>\n';
    embedded.forEach(function (layer,i) {
      headerHtml += '<div class="cv-progress cv-art-progress cv-overlay-'+i+'" data-reader-text-ignore' + motionAttr(layer.art) + '>'+field(layer.art.field)+layer.art.labelHtml+'</div>\n';
    });
    var footerHtml = renderBarHtml("cv-footer", footer);
    var titleHeadHtml = titleHeadVar ? '  <div class="cv-title-head" aria-hidden="true"></div>\n' : "";

    var firstPageHtml = '<article class="cv-page cv-first">\n  <div class="cv-bg" aria-hidden="true"></div>\n' + headerHtml + titleHeadHtml + '  <main class="cv-flow" data-reader-flow="body" data-reader-order="1" data-reader-flow-pagination="columns"></main>\n' + footerHtml + "</article>";
    var otherPageHtml = '<article class="cv-page">\n  <div class="cv-bg" aria-hidden="true"></div>\n' + headerHtml + '  <main class="cv-flow" data-reader-flow="body" data-reader-order="1" data-reader-flow-pagination="columns"></main>\n' + footerHtml + "</article>";

    var cssLines = [];
    // The host defines --reader-font-size and --reader-line-height, so var()
    // fallbacks alone would leave every source at the host's 18px / 1.7.
    function typeVars(style) {
      return ":root { --reader-font-size: " + style.fontSize + "px; --reader-line-height: " + style.lineHeight + "; }";
    }
    cssLines.push(typeVars(day));
    if (imageVars.length) cssLines.push(":root {\n  " + imageVars.join(";\n  ") + ";\n}");
    cssLines.push("html, body { margin: 0; padding: 0; background: " + (day.bgColor || "#FFFFFF") + "; color: " + (day.textColor || "#303030") + "; }");
    cssLines.push("[data-reader-page] { padding: 0; }");
    cssLines.push(".cv-page, .cv-page * { box-sizing: border-box; }");
    cssLines.push(".cv-page { position: relative; width: 100%; height: 100%; overflow: hidden; display: flex; flex-direction: column; padding: " + (spec.safeTop === false ? "0" : "var(--reader-safe-top, 0px)") + " var(--reader-safe-right, 0px) " + (spec.safeBottom === false ? "0" : "var(--reader-safe-bottom, 0px)") + " var(--reader-safe-left, 0px); background: " + (day.bgColor || "#FFFFFF") + "; color: " + (day.textColor || "#303030") + "; font-family: " + mainFontFamily + "; }");
    function backgroundStyle(mode, imageVar) {
      if (!imageVar) return "none; opacity: 1; filter: none";
      var size = /^(fill$|nineSlice:)/.test(mode.bgFit) ? "100% 100%" : mode.bgFit === "contain" ? "contain" : "cover";
      var blur = Math.min(64, Math.max(0, number(mode.bgBlur, 0)));
      return "var(--" + imageVar + ") center / " + size + " no-repeat; opacity: " +
        Math.max(0, Math.min(1, number(mode.bgOpacity, 1))) + "; filter: " + (blur ? "blur(" + blur + "px)" : "none");
    }
    function backgroundNineSliceDecl(mode, imageVar) {
      if (!imageVar || !mode || !mode.bgImage || !/^nineSlice:/i.test(String(mode.bgFit || ""))) return "";
      var ext = detectImageExtension(mode.bgImage, "bg.png");
      if (ext === "img") ext = "png";
      var dims = imageDimensions(mode.bgImage, ext, 0);
      var ns = parseReedenNineSlice(String(mode.bgFit).replace(/^nineSlice:/i, "").trim(), dims.width, dims.height, false);
      if (!ns || !(dims.width > 0 && dims.height > 0)) return "";
      var leftPx = Math.max(0, Math.round(ns.npLeft * dims.width)), rightPx = Math.max(0, Math.round(ns.npRight * dims.width));
      var topPx = Math.max(0, Math.round(ns.npTop * dims.height)), bottomPx = Math.max(0, Math.round(ns.npBottom * dims.height));
      var horizontal = sliceAxis(leftPx, rightPx, dims.width), vertical = sliceAxis(topPx, bottomPx, dims.height);
      var density = Math.max(2, dims.width / 360, dims.height / 720);
      var round1 = function (v) { return Math.round(v * 10) / 10; };
      var sides = [round1(topPx / density), round1(rightPx / density), round1(bottomPx / density), round1(leftPx / density)];
      var blur = Math.min(64, Math.max(0, number(mode.bgBlur, 0)));
      return "background: none; border-style: solid; border-color: transparent; border-width: 0; border-image-source: var(--" + imageVar +
        "); border-image-slice: " + vertical[0] + "% " + horizontal[1] + "% " + vertical[1] + "% " + horizontal[0] + "% fill; border-image-width: " +
        frameWidths(sides, function (n) { return n + "px"; }) + "; border-image-outset: 0; border-image-repeat: stretch; opacity: " +
        Math.max(0, Math.min(1, number(mode.bgOpacity, 1))) + "; filter: " + (blur ? "blur(" + blur + "px)" : "none");
    }
    var dayBgNsDecl = backgroundNineSliceDecl(day, dayBgVar);
    cssLines.push(".cv-bg { position: absolute; inset: 0; pointer-events: none; z-index: 0; " + (dayBgNsDecl || ("background: " + backgroundStyle(day, dayBgVar))) + "; }");
    cssLines.push(".cv-header, .cv-footer { position: relative; z-index: 2; display: flex; align-items: center; color: " + (day.barColor || day.accentColor || day.textColor || "#666666") + "; }");
    cssLines.push("[data-cv-value] > [data-reader-field], .cv-night-bar { display:none; }");
    cssLines.push("@media (prefers-color-scheme: dark) { .cv-day-bar { display:none; } .cv-night-bar { display:flex; } }");
    [header, footer].forEach(function (bar, index) {
      if (bar.divider) {
        var edgeStyle = index ? ".cv-footer::after { top: 0; " : ".cv-header::after { bottom: 0; ";
        cssLines.push(edgeStyle + "content:''; position:absolute; left:0; right:0; height:1px; background:currentColor; opacity:0.2; pointer-events:none; }");
      }
      [bar, bar.night].forEach(function (style, dark) {
        if (!style) return;
        var rawTop = preciseLayoutValue(style.top, 0), rawBottom = preciseLayoutValue(style.bottom, 0);
        if (!index && rawTop < 0) { rawBottom = Math.max(0, rawBottom + rawTop); rawTop = 0; }
        if (index && rawBottom < 0) { rawTop = Math.max(0, rawTop + rawBottom); rawBottom = 0; }
        var padding = [rawTop, style.rightPad, rawBottom, style.leftPad].map(function (v) { return Math.max(0, preciseLayoutValue(v,0)); });
        var selector = (index ? ".cv-footer" : ".cv-header") + (dark ? ".cv-night-bar" : "");
        var gaps = padding.map(function (v) { return v+"px"; });
        if (style.reserve) {
          gaps[0] = Math.min(10,padding[0])+"px";
          gaps[2] = "clamp(8vh," + Math.max(0,Math.round(padding[0]+padding[2]-10)) + "px,12vh)";
        }
        if (style.progressTrack) {
          gaps[0] = "max(" + gaps[0] + ",calc(7.5vh - .5em))";
          gaps[1] = gaps[3] = "12%";
          gaps[2] = "max(0px,calc(2.9vh - var(--reader-safe-bottom,0px) - .6em))";
          cssLines.push(selector+" .cv-slot .cv-progress { max-width:none; width:100%; line-height:1.2; }");
          cssLines.push(selector+" .cv-slot:nth-child(n) { text-align:center; line-height:1.2; }");
        }
        if (style.tallHeader) {
          gaps[0] = "max(0px,calc(12vh - var(--reader-safe-top,0px)))";
          gaps[1] = "max(" + gaps[1] + ",4%)";
          gaps[3] = "min("+style.tallHeader+"px,52%)";
        }
        if (style.edgeInset && !style.progressTrack && !style.tallHeader) {
          // Keep the slot center on the painted strip when a fill background shrinks.
          var edge = index ? 2 : 0;
          if (style.scaleEdge && padding[edge] > style.size) {
            var safe = index ? "var(--reader-safe-bottom,0px)" : "0px";
            var center = padding[edge] + style.size*.65 + (index ? 10 : 0);
            gaps[edge] = "clamp(0px,calc("+Math.round(center/8.6*100)/100+"vh - .65em - "+safe+"),"+padding[edge]*1.25+"px)";
          }
          if (!padding[1]) gaps[1] = "min(4vw,16px)";
          if (!padding[3]) gaps[3] = "min(4vw,16px)";
        }
        if (style.largeGap) gaps[2] = "min("+Math.min(26,padding[2]/8)+"vh,"+padding[2]*1.25+"px)";
        else if (style.headerGap) gaps[2] = "clamp(12px,3.4vh," + padding[2] + "px)";
        var barFont = index ? spec.footerFontId : spec.headerFontId;
        var family = barFont ? 'font-family: "legado-resource-' + barFont + '", ' + mainFontFamily + '; ' : '';
        var fontSize = number(style.size,12);
        if (spec.nativeReader) fontSize = fontSize > 0 ? fontSize : 12;
        else fontSize = Math.max(9,fontSize);
        cssLines.push(selector + " { " + family + "padding: " + gaps.join(" ") + "; font-size: " + fontSize + "px; line-height: " + preciseLayoutValue(nativeLineRatio,1.172) + "; }");
      });
    });
    var showProgress = firstPageHtml.indexOf("cv-progress") !== -1;
    var hasMotion = !!(artwork && artwork.motion) || embedded.some(function (layer) { return layer.art.motion; });
    if (hasMotion) cssLines.push(".cv-progress[data-op-motion]{background-image:var(--op-frame,var(--cv-dim))!important}.cv-progress[data-op-motion]:after{display:none!important}");
    if (artwork || embedded.length) {
      var rest = "calc(100% - var(--cv-percent,0%))";
      var crop = {ttb:"0 0 "+rest+" 0",btt:rest+" 0 0 0",rtl:"0 0 0 "+rest,ltr:"0 "+rest+" 0 0"};
      embedded.forEach(function (layer,i) {
        var art = layer.art, item = layer.item, selector = ".cv-overlay-"+i;
        var fit = item.fit === "cover" ? "cover" : item.fit === "fill" ? "100% 100%" : "contain";
        var clip = crop[art.direction];
        if (art.invert) clip = clip.replace(rest,"var(--cv-percent,0%)");
        cssLines.push(selector+"{"+art.light+progressPosition(item,art.aspect)+"z-index:"+(item.layer === "below" ? 0 : 3)+";pointer-events:none;background:var(--cv-dim) center/"+fit+" no-repeat;}",
          selector+" span{position:absolute;visibility:hidden;}",
          selector+":after{content:'';position:absolute;inset:0;background:var(--cv-lit) center/"+fit+" no-repeat;clip-path:inset("+clip+");}",
          "@media(prefers-color-scheme:"+(layer.night ? "light" : "dark")+"){"+selector+"{display:none;}}");
        if (/^(first|firstPage|chapterStart)$/.test(item.showOn)) cssLines.push(".cv-page:not(.cv-first) "+selector+"{display:none;}");
        if (/^(other|otherPages|exceptFirst)$/.test(item.showOn)) cssLines.push(".cv-first "+selector+"{display:none;}");
      });
      if (artwork) {
      if (artwork.invert) crop[artwork.direction] = crop[artwork.direction].replace(rest,"var(--cv-percent,0%)");
      var place = artwork.vertical
        ? "position:absolute;right:2px;top:50%;transform:translateY(-50%);width:16px;height:"+ (16/artwork.aspect) +"px;max-height:70%;"
        : "position:relative;align-self:center;width:70%;max-width:320px;aspect-ratio:"+artwork.aspect+";max-height:30px;flex:none;margin:3px 0;";
      cssLines.push(".cv-art-progress{"+artwork.light+place+"z-index:3;pointer-events:none;background:var(--cv-dim) center/100% 100% no-repeat;}",
        ".cv-art-progress span{position:absolute;visibility:hidden;}",
        ".cv-art-progress:after{content:'';position:absolute;inset:0;background:var(--cv-lit) center/100% 100% no-repeat;clip-path:inset("+(crop[artwork.direction] || crop.ltr)+");}",
        "@media(prefers-color-scheme:dark){.cv-art-progress{"+artwork.dark+"}}");
      if (artwork.vertical) cssLines.push(".cv-page .cv-flow{padding-right:max(20px,"+number(day.padRight,0)+"px);}");
      }
    } else if (showProgress) {
      cssLines.push(".cv-progress { display:inline-block; width:100%; max-width:9em; position:relative; text-align:center; vertical-align:top; }");
      cssLines.push(".cv-progress::before,.cv-progress::after { content:''; position:absolute; left:0; bottom:0; height:2px; width:100%; border-radius:2px; background:currentColor; opacity:.22; }");
      cssLines.push(".cv-progress::after { width:var(--cv-percent,0%); opacity:1; }");
    }
    cssLines.push(".cv-slot { flex: 1 1 0; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }");
    cssLines.push(".cv-slot:nth-child(1) { text-align: left; } .cv-slot:nth-child(2) { text-align: center; } .cv-slot:nth-child(3) { text-align: right; }");
    if (titleHeadVar) cssLines.push(".cv-title-head { position: relative; z-index: 2; height: 96px; margin: 4px " + Math.max(0, number(day.padRight, 20)) + "px 0 " + Math.max(0, number(day.padLeft, 20)) + "px; background: var(--" + titleHeadVar + ") center / contain no-repeat; }");
    function addTypography(rules, style) {
      if (style.systemFallback || day.systemFallback) rules.push(".cv-flow { font-family:" + (style.systemFallback ? "system-ui,sans-serif" : "inherit") + "; }");
      rules.push(".cv-flow { position: relative; z-index: 2; flex: 1 1 auto; min-height: 0; overflow: hidden; padding: " + Math.max(0, number(style.padTop, 16)) + "px " + Math.max(0, number(style.padRight, 20)) + "px " + Math.max(0, number(style.padBottom, 16)) + "px " + Math.max(0, number(style.padLeft, 20)) + "px; font-size: var(--reader-font-size, " + number(style.fontSize, 17) + "px); line-height: var(--reader-line-height, " + number(style.lineHeight, 1.65) + "); letter-spacing: " + number(style.letterSpacingEm, 0) + "em; font-weight: " + number(style.fontWeight, 400) + "; }");
      rules.push(".reader-chapter-title { font-family: " + titleFontFamily + "; font-size: " + number(style.titleSize, 21) + "px; font-weight: " + number(style.titleWeight, 700) + "; color: " + (style.titleColor || style.accentColor || style.textColor || "#303030") + "; text-align: " + (style.titleAlign || "left") + "; margin: " + Math.max(0, number(style.titleTop, 0)) + "px 0 " + Math.max(0, number(style.titleBottom, 16)) + "px; line-height: " + number(style.titleLineHeight, 1.4) + "; }");
      rules.push(".reader-paragraph { margin: 0 0 " + Math.max(0, number(style.paraSpacingPx, 8)) + "px; text-indent: " + (style.indent || "0") + "; text-align: justify; }");
      if (spec.nativeReader) {
        rules.push(".reader-chapter-title { " + nativeHeadingCss(style.titleLineHeight, style.titleParagraphGap, style.lineHeight, style.fontSize) + " }");
        rules.push(".reader-paragraph { orphans:1; widows:1; }");
      }
      if (style.hiddenTitle) rules.push(".reader-chapter-title { display: none; }");
      if (style.italic) rules.push(".reader-paragraph { font-style: italic; }");
      rules.push(".reader-paragraph { text-decoration: " + (style.underline ? "underline " + style.underline : "none") + "; text-decoration-thickness: " + style.underlineHeight + "px; }");
      if (style.underline && style.underlineInk) {
        rules.push(".reader-paragraph { text-decoration-color:" + style.underlineInk + "; text-underline-offset:" + style.underlineOffset + "px; text-decoration-skip-ink:none; }");
      } else if (style.underline && style.underlineOpacity != null) {
        var rgb = colorToSignedInt(style.underlineColor || style.textColor,"#FF303030");
        rules.push(".reader-paragraph { text-decoration-color:rgba(" + [rgb>>16&255,rgb>>8&255,rgb&255,style.underlineOpacity].join(",")+
          "); text-underline-offset:"+style.underlineOffset+"px; }");
      }
    }
    function addBarColors(rules, style) {
      if (style.headerColor) rules.push(".cv-header { color: " + style.headerColor + "; }");
      if (style.footerColor) rules.push(".cv-footer { color: " + style.footerColor + "; }");
    }
    addBarColors(cssLines, day);
    addTypography(cssLines, day);
    cssLines.push(".reader-paragraph[data-reader-continuation] { text-indent: 0; }");
    if (dayTitleStyleCss) {
      (dayTitleStyleCss === nightTitleStyleCss ? cssLines : ruleCssLightOnly).push(".cv-first .reader-chapter-title { " + dayTitleStyleCss + " }");
    }
    var nt = spec.numberTitle;
    if (spec.titleSegments) cssLines.push(splitTitleCss(spec.titleSegments));
    if (nt) {
      var ntDay = nt.dayCss || "", ntNight = nt.nightCss || "";
      if (ntDay && ntDay === ntNight) cssLines.push(ntDay);
      else if (ntDay) ruleCssLightOnly.push(ntDay);
    }
    if (ruleCssDay.length) cssLines.push(ruleCssDay.join("\n"));
    if (ruleCssLightOnly.length) cssLines.push("@media (prefers-color-scheme: light) {\n" + ruleCssLightOnly.join("\n") + "\n}");

    var darkBlock = [];
    if (night.fontSize) {
      darkBlock.push(typeVars(night));
      addTypography(darkBlock, night);
    }
    if (night.underlineInk && night.underlineInk !== day.underlineInk) {
      darkBlock.push("  .reader-paragraph { text-decoration-color:" + night.underlineInk + "; }");
    }
    darkBlock.push("  html, body { background: " + (night.bgColor || "#121212") + "; color: " + (night.textColor || "#CCCCCC") + "; }");
    darkBlock.push("  .cv-page { background: " + (night.bgColor || "#121212") + "; color: " + (night.textColor || "#CCCCCC") + "; }");
    var nightBgNsDecl = backgroundNineSliceDecl(night, nightBgVar);
    darkBlock.push("  .cv-bg { " + (nightBgNsDecl || ("background: " + backgroundStyle(night, nightBgVar) + (dayBgNsDecl ? "; border-image: none" : ""))) + "; }");
    darkBlock.push("  .cv-header, .cv-footer { color: " + (night.barColor || night.accentColor || night.textColor || "#999999") + "; }");
    addBarColors(darkBlock, night);
    darkBlock.push("  .reader-chapter-title { color: " + (night.titleColor || night.accentColor || night.textColor || "#CCCCCC") + "; }");
    if (nightTitleStyleCss && nightTitleStyleCss !== dayTitleStyleCss) darkBlock.push("  .cv-first .reader-chapter-title { " + nightTitleStyleCss + " }");
    if (nt && nt.nightCss && nt.nightCss !== nt.dayCss) darkBlock.push(nt.nightCss.split("\n").map(function (l) { return "  " + l; }).join("\n"));
    if (ruleCssNight.length) darkBlock.push(ruleCssNight.map(function (line) { return "  " + line; }).join("\n"));
    cssLines.push("@media (prefers-color-scheme: dark) {\n" + darkBlock.join("\n") + "\n}");

    var templateObj = {
      id: makeId(),
      name: name,
      description: spec.description || "由 ThemeConverter 生成的 Reading Archive 阅读模板（含高亮与日夜双模式）",
      type: "paged",
      schemaVersion: 1,
      css: cssLines.join("\n"),
      firstPageHtml: firstPageHtml,
      otherPageHtml: otherPageHtml,
      scrollHtml: "",
      javascript: buildTemplateHighlightRuntimeJs(rulesMeta, showProgress, firstPageHtml.indexOf("data-cv-value") !== -1, Boolean(nt), hasMotion, spec.titleSegments, spec.justify, spec.nativeReader)
    };
    if (fontAssets.length) templateObj.fontAssets = fontAssets;
    templateObj = applyTemplateScheme(templateObj, options && options.templateScheme);
    name = templateObj.name;
    // The editor already has a local store. It only needs new slices and
    // the rule definitions, not a compressed copy to immediately reopen.
    if (options && options.ruleImport === true) {
      return { name:name, archive:output, template:templateObj, ruleCount:rulesMeta.length, fontCount:fontAssets.length };
    }
    var serialized = JSON.stringify(templateObj);
    if (encoder.encode(serialized).length > 1572864) throw new Error("模板内容超过 1.5 MiB，请减少高亮规则。");
    output.file("readerTemplate.json", serialized);
    return {
      name: name,
      bytes: await generateThemeZip(output),
      template: templateObj,
      ruleCount: rulesMeta.length,
      fontCount: fontAssets.length,
      rawImageBytes: totalRawImageBytes
    };
  }
  function templateLineHeight(size, physical) {
    // The base line and extra spacing both use the font's measured height.
    return preciseLayoutValue(Math.max(0.5, (estimatedTextHeight(size) + physical.normalLineExtraDp) / size), 1.65);
  }
  function defaultSliceSidesEm(ns, size) {
    if (!ns || !(ns.imgW > 0 && ns.imgH > 0)) return null;
    var base = Math.max(10, number(size, 17));
    var leftPx = Math.max(0, Math.round(ns.npLeft * ns.imgW));
    var rightPx = Math.max(0, Math.round(ns.npRight * ns.imgW));
    if (leftPx + rightPx >= ns.imgW) {
      leftPx = Math.max(0, Math.min(leftPx, ns.imgW - 1));
      rightPx = Math.max(0, Math.min(rightPx, ns.imgW - 1 - leftPx));
    }
    var topPx = Math.max(0, Math.round(ns.npTop * ns.imgH));
    var bottomPx = Math.max(0, Math.round(ns.npBottom * ns.imgH));
    if (topPx + bottomPx >= ns.imgH) {
      topPx = Math.max(0, Math.min(topPx, ns.imgH - 1));
      bottomPx = Math.max(0, Math.min(bottomPx, ns.imgH - 1 - topPx));
    }
    var density = ns.imgH / (base * 1.2);
    var nsScale = number(ns.scale, 1);
    var toEm = function (px) { return Math.round(((px / density) * nsScale / base) * 100) / 100; };
    return [toEm(topPx), toEm(rightPx), toEm(bottomPx), toEm(leftPx)];
  }
  // A fixed-height inline box can use three full-height columns. Scaling
  // all rows by the same factor is equivalent to painting all nine cells
  // at that height, without two horizontal WebView rounding seams.
  // An author can put a one-pixel stretch seam in the middle of a long
  // stretch of plain paper. Keeping all that paper attached to the corners
  // makes CSS squeeze the illustrations on short lines. Only discard blank
  // columns adjacent to the seam. The centre and editable box stay original.
  async function measuredInlineTemplateFrame(bytes, ns, css, size) {
    var frame = inlineTemplateFrame(ns, css, size);
    var w = ns.imgW, h = ns.imgH, sides = frame.sliceSides;
    if (!bytes || w < 12 || sides[1] + sides[3] < 1.5) return frame;
    var seam = nineSliceRegions(w,h,ns).cc, cols = [seam[0], w-seam[2]];
    if (!Object.prototype.hasOwnProperty.call(ns,"stripCaps")) {
      var zone = await inspectStretchColumns(bytes,{width:w,height:h},cols,ns.content);
      ns.stripCaps = null;
      if (zone && !zone.anchor && Math.max.apply(null,zone.minimum) > Math.max(1,w*.01)) {
        var caps = cols.map(function (col,i) {
          var edge = Math.max(zone.minimum[i], Math.ceil(h*.055));
          return edge < col*.9 ? edge : col;
        });
        if (caps[0] < cols[0] || caps[1] < cols[1]) ns.stripCaps = [caps[0]/w,caps[1]/w];
      }
    }
    if (ns.stripCaps) cols.forEach(function (col,i) {
      if (!col) return;
      var side = i ? 1 : 3;
      sides[side] = Math.round(sides[side]*Math.round(ns.stripCaps[i]*w)*1000/col)/1000;
    });
    return frame;
  }
  function inlineTemplateFrame(ns, css, size) {
    var inkSize = parseCssLengthPx(css["font-size"], size) || size;
    inkSize = Math.max(size * .5, Math.min(size * 3, inkSize));
    function unit(prop) { return (parseCssLengthPx(css[prop], inkSize) || 0) / inkSize; }
    function pad(side) { return Math.max(0, unit("padding-" + side)); }
    function round(v) { return Math.round(v * 1000) / 1000; }
    function em(v) { return round(v) + "em"; }
    var box = ns.content, md3 = css["--md3-center-scale"] != null;
    var fullBand = !box && !md3 && !ns.npTop && !ns.npBottom && (pad("left") || pad("right")) && ns.imgW > ns.imgH*2;
    var top = pad("top"), bottom = pad("bottom");
    var aspect = ns.imgW / ns.imgH, height;
    if (box || md3) {
      var band = box || ns;
      var y = band.npTop + band.npBottom;
      var scale = md3 ? number(css["--md3-center-scale"], 1) : number(ns.rawScale, 1);
      height = Math.max(1, Math.min(3.25, scale / Math.max(.25, 1-y)));
      top = y ? (height - 1) * band.npTop / y : (height - 1) / 2;
      bottom = height - 1 - top;
    } else {
      if (fullBand) top = bottom = .25;
      var extra = top+bottom;
      height = Math.max(1, Math.min(3.25, Math.max(1.2,1+extra)*number(ns.rawScale,1)));
      top = extra ? (height-1)*top/extra : (height-1)/2;
      bottom = height-1-top;
    }
    var width = height * aspect;
    var regions = nineSliceRegions(ns.imgW, ns.imgH, ns);
    var cutL = regions.cl[2] * height/ns.imgH, cutR = (ns.imgW-regions.cr[0])*height/ns.imgH;
    var margin = [unit("margin-left"),unit("margin-right")];
    function reserve(side, i, cap, safe) {
      var nominal = pad(side);
      if (md3) {
        var off = css["--md3-offset-"+side] == null ? nominal : unit("--md3-offset-"+side);
        var advance = css["--md3-advance-"+side] == null ? nominal + margin[i] : unit("--md3-advance-"+side);
        nominal = Math.max(0,cap+off);
        // Native continuations paint into page padding. Archive clips its
        // viewport, so reserve the cap inside the line instead.
        margin[i] = Math.max(0,advance-nominal);
      } else if (box) nominal = Math.max(nominal, safe > 0 ? safe*width+.065 : 0);
      else if (!nominal && css["padding-"+side] == null) nominal = Math.min(cap, 1.5);
      return Math.max(0,Math.min(2.75 * size / inkSize, nominal));
    }
    var left = reserve("left",0,cutL,box && box.npLeft);
    var right = reserve("right",1,cutR,box && box.npRight);
    var fallback = /reeden-font:/i.test(css["font-family"] || "") && number(css["font-weight"],400)<300;
    var result = fallback ? "font-family:inherit; font-weight:inherit; " : "";
    // Inline padding is excluded from the CSS line box. Allow for the
    // larger of the two vertical overhangs, including asymmetric cuts.
    var leading = Math.max(1.25, 1.23 + 2 * Math.max(top,bottom), unit("line-height"));
    result += "line-height:" + round(leading) + "; padding:" + [top,right,bottom,left].map(em).join(" ");
    if (fullBand) result += "; padding-block:.25em";
    if (md3) result += "; margin-left:" + em(margin[0]) + "; margin-right:" + em(margin[1]);
    return {kind:"inline", systemFallback:fallback, inset:round((right+.08)*inkSize/size),
      bleed:round(Math.max(top,bottom)*inkSize/size), css:result, sliceSides:[0,round(cutR),0,round(cutL)]};
  }
  function inlineEdgeMark(item, ns, left, right) {
    if (item.scope === 1 || item.parity || !item.pattern) return null;
    var pattern = item.pattern.replace(/^(?:\(\?[imsu]+\))+/, "");
    var side = "", aspect = ns.imgW/ns.imgH;
    // Some icons have a 1px text box, others have no content box at all.
    // Require a reserved side and an anchored pattern so that an asymmetric
    // dialogue background is never mistaken for an icon.
    if (right >= .45 && right > 3*left && /(^|[^\\])\$/.test(pattern) &&
        (ns.npRight > .55 || (ns.content && ns.content.npRight > .55) || /\\p\{P\}/.test(pattern))) side="right";
    if (left >= .45 && left > 3*right && /^\^/.test(pattern) &&
        (ns.npLeft > .55 || (ns.content && ns.content.npLeft > .55))) side="left";
    if (!side) return null;
    var w = Math.min(2.65, aspect * 2.1, side === "right" ? right : left);
    return {kind:"mark", side:side, width:w, height:w/aspect};
  }
  // A Reeden content rectangle describes usable text space, independently
  // of the (often one-pixel) strip that supplies the stretch texture.
  // Only infer paragraph layout when both the expression and the layout
  // describe a whole line. An alternative inside a class/group is harmless,
  // but top-level alternatives may match just one end of a paragraph.
  function wholeLineMark(pattern) {
    var s = String(pattern || "").replace(/^(?:\(\?[imsu]+\))+/, "");
    var depth = 0, inClass = false, escaped = false;
    for (var i=0; i<s.length; i++) {
      var c = s[i];
      if (c === "\\") { i++; if (i === s.length-1) escaped=true; continue; }
      if (inClass) { if (c === "]") inClass=false; continue; }
      if (c === "[") inClass=true;
      else if (c === "(") depth++;
      else if (c === ")") depth--;
      else if (c === "|" && !depth) return false;
    }
    return !escaped && !depth && !inClass && /^(?:\^|\.[*+])/.test(s) && /(?:\$|(?:^|[^\\])\.[*+])$/.test(s);
  }
  async function templateFrame(item, css, image, size) {
    var ns = image && image.nineSlice;
    if (!ns || !ns.imgW || !ns.imgH || item.parity) return null;
    function pad(side) { return Math.max(0, parseCssLengthPx(css["padding-"+side], size) || 0) / size; }
    var box = ns.content, aspect = ns.imgW / ns.imgH;
    var top = pad("top"), bottom = pad("bottom"), left = pad("left"), right = pad("right");
    var title = item.scope === 1 && (item.titleOnly || /^(?:\(\?[imsu]+\))?\^\.[+*]\$/.test(item.pattern));
    if (title && !box) {
      // Placement of a full-title ornament follows the authored coordinates.
      // Rounding the frame to a reduced bitmap may erase its edge anchor.
      var original = css["reeden-background-nine-slice"] || css["--reeden-background-nine-slice"];
      var layout = parseReedenNineSlice(original,0,0,false) || ns;
      if (top >= 2 && top >= 2*bottom && !left && !right && aspect >= 1 &&
          Math.abs(layout.npLeft-.5)<.04 && Math.abs(layout.npTop-.5)<.04) {
        return {kind:"ornament", top:top*size, bottom:bottom*size, ratio:aspect};
      }
      if (Math.max(layout.npTop,layout.npBottom,layout.npLeft,layout.npRight) > .97) {
        var anchor = (layout.npRight > .97 ? "right" : layout.npLeft > .97 ? "left" : "center") +
          (layout.npTop > .97 ? " top" : layout.npBottom > .97 ? " bottom" : " center");
        return {kind:"illustration",anchor:anchor,aspect:aspect,top:top,bottom:bottom,left:left,right:right};
      }
    }
    if (title && box && css["text-align"] === "center") {
      var height = Math.max(2.6, Math.min(5,1.75*ns.scale));
      function em(n) { return Math.round(n*100)/100 + "em"; }
      var width = height * aspect;
      var sides = [ns.npTop*height,ns.npRight*width,ns.npBottom*height,ns.npLeft*width];
      var caps = sides.map(em).join(" ") + "; border-image-width:" + frameWidths(sides,em);
      var x = Math.min(2.25, Math.max(1, left, right, width*Math.max(box.npLeft,box.npRight)+0.3));
      var y = Math.max(1.25, height - 1.25);
      var split = Math.min(0.72,Math.max(0.28,box.npTop/(box.npTop+box.npBottom || 1)));
      return {kind:"title", css:"font-family:inherit; font-weight:500; line-height:1.35; overflow-wrap:anywhere; " +
        "margin:0 auto .94em; max-width:100%; width:fit-content; min-width:min(11em,100%); padding:" +
        [em(Math.max(y*split,top)),em(x),em(Math.max(y*(1-split),bottom)),em(x)].join(" ") + "; border-image-width:" + caps};
    }
    if (title) return null;
    // Blocks and floating initials own a single box. Their vertical centre
    // really stretches across lines, so keep the original two-axis slice.
    var floated = /^(left|right)$/.test(css.float);
    var paragraph = !css.display && !floated && wholeLineMark(item.pattern) &&
      (css["text-align"] || css["text-indent"] || ns.content && ns.rawScale > 1 ||
       Math.max(parseCssLengthPx(css["margin-left"],size)||0,parseCssLengthPx(css["margin-right"],size)||0) >= size);
    if (paragraph || /^(block|inline-block)$/.test(css.display) || floated) {
      if (paragraph) ns.isBlock = true;
      return {kind:"block",css:paragraph ? "display:block; box-sizing:border-box; max-width:100%; overflow-wrap:anywhere" : "box-sizing:border-box"};
    }
    return inlineEdgeMark(item, ns, left, right) || measuredInlineTemplateFrame(image.bytes, ns, css, size);
  }
  function templateRuleBuilder(rule, palette, image, frame, size, fragmentBackground, inkOverride) {
    return function (name) {
      var end = frame && frame.kind === "mark";
      if (frame && frame.kind === "block") fragmentBackground = false;
      var ornament = frame && (frame.kind === "ornament" || frame.kind === "illustration");
      var sliceSides = (frame && frame.sliceSides) || (fragmentBackground && !end && !ornament && image && image.nineSlice ? defaultSliceSidesEm(image.nineSlice, size) : null);
      var layeredFragment = Boolean(fragmentBackground && sliceSides);
      var result = sanitizeTemplateCss(ruleStyle(rule), palette, end || ornament ? "" : name, image && image.nineSlice, size, "", layeredFragment ? "slice" : fragmentBackground);
      if (inkOverride) result += "; color:" + stripAlpha(inkOverride);
      if (!name) return result;
      if (!frame) return layeredFragment ? result + "; __CV_FRAME9_" + sliceSides.join("_") + "__" : result;
      if (frame.kind === "illustration") {
        // Reserve the actual painted width, including transparent pixels.
        // Padding and background share one bound even as titles wrap.
        var side = frame.anchor.indexOf("center") !== 0;
        var vertical = /(?:top|bottom)$/.test(frame.anchor);
        var gap = side ? Math.min(3,3.6*frame.aspect) : Math.min(3,7/frame.aspect);
        var graphic = side ? gap+"em auto" : "auto "+gap+"em";
        var pads = [frame.top,frame.right,frame.bottom,frame.left].map(function(v){return Math.min(v,1.25);});
        var edge = side ? (frame.anchor.indexOf("right") === 0 ? 1 : 3) : (/bottom$/.test(frame.anchor) ? 2 : 0);
        if (!side) pads[1] = pads[3] = 0;
        pads[edge] = Math.max(gap+.1,pads[edge]);
        var bgPos = side ? (vertical ? frame.anchor : frame.anchor.split(" ")[0]+" center") : frame.anchor;
        return result + "; display:block; box-sizing:border-box; line-height:1.45; overflow-wrap:anywhere; margin:0 auto .65em; " +
          "padding:" + pads.map(function(v){return Math.round(v*100)/100+"em";}).join(" ") +
          "; min-height:" + (side ? Math.ceil(100*gap/frame.aspect)/100 : gap+1.5) + "em" +
          "; background:var(--"+name+") "+bgPos+" / "+graphic+" no-repeat";
      }
      if (ornament) {
        var maxWidth = Math.round(frame.top*frame.ratio*2);
        return result + "; display:block; text-align:center; line-height:1.4; overflow-wrap:anywhere; " +
          "padding:min(" + frame.top + "px," + preciseLayoutValue(50/frame.ratio,20) + "%) 0 " +
          Math.min(frame.bottom,size*1.25) + "px; background:var(--"+name+") center top / min(100%,"+maxWidth+"px) auto no-repeat";
      }
      if (end) {
        var width = preciseLayoutValue(frame.width,1.25), gap = preciseLayoutValue(width+.08,1);
        var y = preciseLayoutValue(Math.max(0, (frame.height-1)/2),0);
        return result + "; padding:" + y + "em " + (frame.side === "right" ? gap : 0) + "em " + y + "em " +
          (frame.side === "left" ? gap : 0) + "em; line-height:" + preciseLayoutValue(Math.max(1.25,frame.height+.25),1.25) +
          "; background:var(--"+name+") " + frame.side + " center / " + width + "em auto no-repeat";
      }
      return result + "; " + frame.css + (layeredFragment ? "; __CV_FRAME9_" + sliceSides.join("_") + "__" : "");
    };
  }
  // Both complete themes and standalone groups use the original Reeden
  // CSS here. MD3's fallback colours and regex dialect never feed this path.
  async function reedenTemplateMarks(context, warnings, options) {
    var parsed = context.parsed, dayMode = context.dayMode, nightMode = context.nightMode;
    var dayLayout = context.dayLayout, nightLayout = context.nightLayout;
    var daySpec = context.daySpec, nightSpec = context.nightSpec;
    var dayPal = context.dayPal, nightPal = context.nightPal;
    var collected = [];
    var seenByKey = Object.create(null);
    var hasCustomFont = false;
    var parityCount = 0;
    var htmlCount = 0;

    function addModeRules(entries, modeKind) {
      var reserved = nightIds(entries,modeKind);
      (entries || []).forEach(function (entry) {
        var r = entry && entry.rule;
        if (!r || typeof r !== "object") return;
        var ruleOptions = parseNested(r.options);
        var matchScope = ruleOptions && ruleOptions.match && ruleOptions.match.scope ? String(ruleOptions.match.scope).toLowerCase() : "";
        var parity = ruleOptions && ruleOptions.match && ruleOptions.match.parity ? String(ruleOptions.match.parity).toLowerCase() : "";
        var rawKw = String(r.keyword || "").replace(/\r\n?/g, "\n");
        var targetRaw = String(r.target || "all").toLowerCase();
        var scope = 0;
        if (r.titleOnly || targetRaw === "title" || targetRaw.indexOf("title") >= 0 || targetRaw.indexOf("标题") >= 0) scope = 1;
        else if (targetRaw === "body" || targetRaw === "content" || targetRaw === "text" || targetRaw.indexOf("正文") >= 0) scope = 2;
        if (scope === 0 && (matchScope === "paragraph" || parity)) scope = 2;
        var isWholeParagraph = matchScope === "paragraph" || Boolean(parity);
        var pat = !rawKw.trim() ? ((scope === 1 || isWholeParagraph) ? "^.+$" : "") : (r.isRegex === false ? rawKw.replace(/[.*+?^${}()|[\]\\]/g, "\\$&") : rawKw);
        var chapter = !isWholeParagraph && scope !== 1 && r.matchAcrossParagraphs !== false;
        var noMatch = !pat && scope !== 1;
        if (noMatch && !extractRawRuleBgBase64(r,parseReedenCss(ruleStyle(r)))) return;
        if (pat && r.caseSensitive === false && !/^\(\?[msu]*i/.test(pat)) pat = "(?i)" + pat;
        var spKey = scope + "\0" + (r.titleOnly ? "1" : "0") + "\0" + parity + "\0" + pat;
        var idKey = entry.id ? "id:" + entry.id : null;
        spKey += "\0" + chapter + "\0" + Boolean(r.isMultiline) + "\0" + (r.replacement || "");
        var peers = seenByKey[spKey];
        if (modeKind === "embedded" && duplicateEmbedded(peers,r)) return;
        var existing = idKey ? seenByKey[idKey] : null;
        if (existing && (existing.signature !== spKey || modeKind === "embedded" ||
            (modeKind === "light" && redRuleKey(existing.lightRule,2) !== redRuleKey(r,2)) ||
            (modeKind === "dark" && existing.darkRule))) {
          existing = null;
          entry = Object.assign({},entry,{id:makeId()});
          idKey = "id:" + entry.id;
        }
        if (!existing && reserved) existing = nightRulePartner(peers,r,reserved);
        if (!existing) {
          if (noMatch) warnings.push("没有匹配词的高亮已保留配图，请编辑并启用。");
          existing = { id:entry.id, fromBound:entry.fromBound, chapter:chapter, off:noMatch || (!entry.fromBound && r.enabled === false), signature: spKey, lightRule: r, darkRule: null, scope: scope, titleOnly: Boolean(r.titleOnly), parity: parity, pattern: pat, multiline: Boolean(r.isMultiline), hasLight: false };
          if (idKey) seenByKey[idKey] = existing;
          if (!seenByKey[spKey]) seenByKey[spKey] = [];
          seenByKey[spKey].push(existing);
          collected.push(existing);
        }
        if (modeKind === "selected") {
          existing.darkRule = entry.darkRule || null;
          existing.mode = entry.mode || "";
          existing.image = entry.image;
        }
        if (modeKind === "light") existing.hasLight = true;
        else if (modeKind === "dark") existing.darkRule = r;
        if (dayMode && dayMode.schema && nightMode && nightMode.schema && modeKind !== "embedded" && modeKind !== "draft") {
          existing.mode = existing.hasLight && existing.darkRule ? "" : modeKind;
        }
      });
    }

    if (context.selected) {
      addModeRules(context.selected, "selected");
    } else if (!(options && options.includeHighlights === false)) {
      if (dayMode && dayMode.schema) addModeRules(extractSchemaHighlightRules(dayMode.schema), "light");
      if (nightMode && nightMode.schema) addModeRules(extractSchemaHighlightRules(nightMode.schema), "dark");
      var embeddedRed01 = await extractEmbeddedRed01HighlightRules(parsed && parsed.zip);
      if (embeddedRed01.length) addModeRules(embeddedRed01, "embedded");
      await restoreMarkDetails(parsed && parsed.zip, collected, addModeRules, warnings);
    }

    async function decodeRuleImage(ruleObj, cssObj, bytes) {
      if (!bytes) {
        var b64 = extractRawRuleBgBase64(ruleObj, cssObj);
        if (!b64) return null;
        var raw = decodeBase64Safe(b64);
        bytes = raw ? await gunzipBytes(raw) : null;
      }
      if (!bytes || bytes.length < 16) return null;
      var ext = detectImageExtension(bytes, "hl.png");
      if (ext === "img") ext = "png";
      var dims = imageDimensions(bytes, ext, 0);
      var rawNs = cssObj["reeden-background-nine-slice"] || cssObj["--reeden-background-nine-slice"];
      var isVarNs = !cssObj["reeden-background-nine-slice"] && Boolean(cssObj["--reeden-background-nine-slice"]);
      var ns = rawNs ? parseReedenNineSlice(rawNs, dims.width, dims.height, isVarNs) : null;
      var scaleNum = 1;
      var scaleM = String(cssObj["reeden-background-nine-slice-scale"] || cssObj["--reeden-background-nine-slice-scale"] || "").trim().match(/^([\d.]+)\s*(%)?$/);
      if (scaleM) scaleNum = scaleM[2] ? Number(scaleM[1]) / 100 : Number(scaleM[1]);
      var rawScale = Number.isFinite(scaleNum) && scaleNum > 0 ? Math.min(5, scaleNum) : 1;
      var content = reedenContentSlice(rawNs);
      if (content) scaleNum /= Math.max(0.25, 1-content.npTop-content.npBottom);
      scaleNum = Math.min(5, scaleNum);
      return {
        bytes: bytes,
        ext: ext,
        nineSlice: ns ? { content: content, npLeft: ns.npLeft, npTop: ns.npTop, npRight: ns.npRight, npBottom: ns.npBottom, imgW: dims.width, imgH: dims.height, scale: Number.isFinite(scaleNum) && scaleNum > 0 ? scaleNum : 1, rawScale: rawScale } : null
      };
    }

    var highlightRules = [];
    for (var ci = 0; ci < collected.length; ci += 1) {
      var item = collected[ci];
      var lr = item.lightRule;
      var dr = item.darkRule || lr;
      var lCss = parseReedenCss(ruleStyle(lr));
      var dCss = parseReedenCss(ruleStyle(dr));
      if (/reeden-font:/i.test(lCss["font-family"] || "") && !/reeden-font:_system/i.test(lCss["font-family"] || "")) hasCustomFont = true;
      var repHtml = sanitizeReplacementHtml(lr.replacement);
      if (item.parity) parityCount += 1;
      if (repHtml) htmlCount += 1;
      var lImg = await decodeRuleImage(lr, lCss, item.image);
      var dImg = item.darkRule ? await decodeRuleImage(dr, dCss) : lImg;
      var lightInk = null, darkInk = null;
      if (lImg && lImg.nineSlice && dImg && dImg.nineSlice && (isPaletteInk(lCss) || isPaletteInk(dCss))) {
        var leftColor = resolveRuleTextColor(lr, lCss, dayPal), rightColor = resolveRuleTextColor(dr, dCss, nightPal);
        if (leftColor && rightColor && leftColor !== rightColor) {
          var dayPaper = await framePaper(lImg.bytes, {width:lImg.nineSlice.imgW,height:lImg.nineSlice.imgH},
            lImg.nineSlice, lImg.nineSlice.content);
          var nightPaper = dImg === lImg ? dayPaper : await framePaper(dImg.bytes, {width:dImg.nineSlice.imgW,height:dImg.nineSlice.imgH},
            dImg.nineSlice, dImg.nineSlice.content);
          if (readableFrameInk(lCss, leftColor, rightColor, dayPaper) !== leftColor) lightInk = rightColor;
          if (readableFrameInk(dCss, rightColor, leftColor, nightPaper) !== rightColor) darkInk = leftColor;
        }
      }
      var lightFrame = await templateFrame(item, lCss, lImg, daySpec.fontSize);
      var darkFrame = await templateFrame(item, dCss, dImg, nightSpec.fontSize);
      function tuneSpacing(style, layout, frame) {
        if (!frame || frame.kind !== "inline") return;
        // Inline decoration extends outside its line box. Reserve room at
        // pagination boundaries without changing spacing between paragraphs.
        if (frame.inset || frame.bleed) {
          var bleed = Math.ceil(style.fontSize * (frame.bleed == null ? .35 : frame.bleed));
          style.padTop = Math.max(bleed, number(style.padTop,0));
          style.padBottom = Math.max(bleed, number(style.padBottom,0));
        }
        if (frame.systemFallback && (!layout.fontFamily || /^(?:reeden-font:)?[a-f0-9-]{32,36}$/i.test(layout.fontFamily))) style.systemFallback = true;
        if (defaultSpacing(layout.lineSpacing)) style.lineHeight = Math.max(style.lineHeight,1.8);
        if (defaultSpacing(layout.paragraphSpacing)) style.paraSpacingPx = preciseLayoutValue(style.fontSize*0.39,6);
        if (layout.letterSpacing === -1 && defaultSpacing(layout.lineSpacing) && defaultSpacing(layout.paragraphSpacing)) style.letterSpacingEm = 0;
      }
      if (!item.off && item.mode !== "dark") tuneSpacing(daySpec, dayLayout, lightFrame);
      if (!item.off && item.mode !== "light") tuneSpacing(nightSpec, nightLayout, darkFrame);
      var blockParity = Boolean(item.parity && !repHtml && /^\^(?:\.\*|\.\+)\$$/.test(item.pattern.replace(/\(\?[ims]+\)/g, "").trim()));

      var titleOnlyRule = item.scope === 1 && !repHtml && (item.titleOnly || /^(?:\(\?[imsu]+\))?\^\.[+*]\$$/.test(item.pattern));
      // Archive paints backgrounds on every wrapped line fragment. Inline
      // frames are reassembled there from real nine-slice PNG tiles below;
      // block-level ornaments can keep the native border-image path.
      var fragmentBackground = !titleOnlyRule && !blockParity;
      var lOpts = parseNested(lr.options), dOpts = parseNested(dr.options);
      var lClasses = lOpts && typeof lOpts.classes === "string" ? lOpts.classes : "";
      var dClasses = dOpts && typeof dOpts.classes === "string" ? dOpts.classes : lClasses;
      highlightRules.push({
        scope: item.scope, mode: item.mode, off:item.off,
        titleOnly: titleOnlyRule,
        parity: item.parity,
        blockParity: blockParity,
        name: lr.name || dr.name, sample: lr.sampleText || dr.sampleText,
        pattern: item.md3 && item.md3.pattern || item.pattern,
        multiline: item.md3 ? /^\(\?[isu]*m/.test(item.md3.pattern || "") : item.multiline,
        chapter: item.chapter, terminalBreak:!!item.md3, lastWins:!!item.md3,
        replacement: repHtml,
        dayImageBytes: lImg && lImg.bytes || null,
        dayImageExt: lImg && lImg.ext || "png",
        daySlice: lImg && lImg.nineSlice || null,
        nightImageBytes: dImg && dImg.bytes || null,
        nightImageExt: dImg && dImg.ext || "png",
        nightSlice: dImg && dImg.nineSlice || null,
        inset: lightFrame && lightFrame.inset || 0,
        nightInset: darkFrame && darkFrame.inset || 0,
        dayBuildCss: templateRuleBuilder(lr,dayPal,lImg,lightFrame,daySpec.fontSize,fragmentBackground,lightInk),
        nightBuildCss: templateRuleBuilder(dr,nightPal,dImg,darkFrame,nightSpec.fontSize,fragmentBackground,darkInk),
        dayExtraCss: templateRuleExtras(lClasses, dayPal, daySpec.fontSize, lCss, lOpts, ""),
        nightExtraCss: templateRuleExtras(dClasses, nightPal, nightSpec.fontSize, dCss, dOpts,
          dOpts && dOpts.keyframes !== (lOpts && lOpts.keyframes) ? "-night" : "")
      });
    }
    return {rules:highlightRules, hasCustomFont:hasCustomFont, richText:!!(parityCount || htmlCount)};
  }
  async function buildArchiveTemplateFromReeden(parsed, warnings, options) {
    warnings = Array.isArray(warnings) ? warnings : [];
    var dayMode = await loadReedenReaderMode(parsed, false, warnings);
    var nightMode = await loadReedenReaderMode(parsed, true, warnings);
    var primary = dayMode && dayMode.schema ? dayMode : (nightMode || dayMode);
    var theme = parsed && parsed.theme || {};
    var dayLayout = primary ? primary.layout : {};
    var daySchema = primary && primary.schema || {};
    var nightSchema = nightMode && nightMode.schema || daySchema;

    var baseSize = Math.max(10, reedenSize(dayLayout));
    var name = safeName((primary && primary.schema && primary.schema.name) || theme.name || "Reeden 转换模板");

    function reedenTypography(layout) {
      var physical = physicalLayoutFromReeden(layout);
      var size = Math.max(10, reedenSize(layout));
      var diff = number(layout.txtTitleFontSizeDiff != null ? layout.txtTitleFontSizeDiff : layout.titleFontSizeDiff, 0);
      var pitch = templateLineHeight(size, physical);
      return {
        fontSize: size,
        lineHeight: pitch,
        letterSpacingEm: layout.letterSpacing === -1 ? 0 : preciseLayoutValue(physical.letterSpacingEm, 0),
        fontWeight: readerWeight(number(layout.textFontWeight, 4) * 100, 400),
        titleSize: Math.max(8, size + diff),
        titleLineHeight: templateLineHeight(size, physical),
        titleWeight: layout.titleBoldEnabled === false ? readerWeight(number(layout.textFontWeight, 4) * 100, 400) : readerWeight(number(layout.titleFontBold, 7) * 100, 700),
        titleAlign: layout.titleAlign === "center" ? "center" : (layout.titleAlign === "right" ? "right" : "left"),
        titleTop: number(layout.titleMarginTop, 0), titleBottom: number(layout.titlePaddingBottom, 20),
        paraSpacingPx: preciseLayoutValue(physical.paragraphEndExtraDp, 0),
        indent: preciseLayoutValue(readerIndent(layout.paragraphIndent).length *
          (parsed.readingo && options && options.nativeSpacing ? 1 + physical.letterSpacingEm : 1), 2) + "em",
        underline: ({ solid: "solid", dashed: "dashed", dotted: "dotted" })[layout.lineUnderlineStyle],
        underlineColor: layout.lineUnderlineColor ? stripAlpha(layout.lineUnderlineColor, "") : "",
        underlineHeight: number(layout.lineUnderlineHeight, 1),
        underlineOpacity: Math.max(0,Math.min(100,number(layout.lineUnderlineOpacity,100)))/100,
        underlineOffset: number(layout.lineUnderlineOffset,0),
        padTop: physical.bodyPaddingDp.top, padRight: physical.bodyPaddingDp.right,
        padBottom: physical.bodyPaddingDp.bottom, padLeft: physical.bodyPaddingDp.left
      };
    }
    var daySpec = Object.assign(reedenTypography(dayLayout), {
      bgColor: daySchema.backgroundColor ? (stripAlpha(daySchema.backgroundColor, "#FFFFFF")) : "#FFFFFF",
      bgImage: primary && primary.image || null,
      bgOpacity: number(daySchema.backgroundImageOpacity, 1),
      bgFit: daySchema.backgroundImageFit, bgBlur: daySchema.backgroundImageBlur,
      textColor: readerCssColor(daySchema.textColor, "#303030"),
      accentColor: readerCssColor(daySchema.primaryColor, "#315F4C"),
      titleColor: readerCssColor(reedenTitleColor(daySchema, theme.light) || daySchema.textColor, "#303030"),
      headerColor: readerCssColor(daySchema.headerStatusBarFontColor, ""),
      footerColor: readerCssColor(daySchema.footerStatusBarFontColor, ""),
    });
    var nightLayout = Object.assign({}, dayLayout, nightMode && nightMode.layout || {});
    var nightSpec = Object.assign(reedenTypography(nightLayout), {
      bgColor: nightSchema.backgroundColor ? stripAlpha(nightSchema.backgroundColor, "#121212") : "#121212",
      bgImage: (nightMode || primary) && (nightMode || primary).image || null,
      bgOpacity: number(nightSchema.backgroundImageOpacity, 1),
      bgFit: nightSchema.backgroundImageFit, bgBlur: nightSchema.backgroundImageBlur,
      textColor: readerCssColor(nightSchema.textColor, "#CCCCCC"),
      accentColor: readerCssColor(nightSchema.primaryColor, "#FE4D55"),
      titleColor: readerCssColor(reedenTitleColor(nightSchema, theme.dark) || nightSchema.textColor, "#CCCCCC"),
      headerColor: readerCssColor(nightSchema.headerStatusBarFontColor, ""),
      footerColor: readerCssColor(nightSchema.footerStatusBarFontColor, "")
    });

    var dayPal = reedenHighlightPalette(theme.light, daySchema, false);
    var nightPal = reedenHighlightPalette(theme.dark, nightSchema, true);
    var marks = await reedenTemplateMarks({parsed:parsed,dayMode:dayMode,nightMode:nightMode,
      dayLayout:dayLayout,nightLayout:nightLayout,daySpec:daySpec,nightSpec:nightSpec,
      dayPal:dayPal,nightPal:nightPal}, warnings, options);
    var highlightRules = marks.rules;

    async function extractBoundTitleForTemplate(schema) {
      var bts = schema && schema.boundTitleStyle;
      if (!bts || typeof bts !== "object") return { rawCss: "", bgBytes: null, nineSlice: null };
      var cDecls = splitCssDeclarations(String(bts.containerCss || "")).filter(function (d) {
        var colon = d.indexOf(":");
        if (colon < 1) return false;
        var p = d.slice(0, colon).trim().toLowerCase();
        if (!/^margin(?:-|$)/.test(p)) return true;
        // boundTitleStyle container margins are explicit title spacing (e.g.
        // a numberTitle badge overrides the reader layout title margins).
        // Keep non-negative margins; the paged host rejects blocks pulled
        // above the top of a flow region.
        return !/(^|[\s(,])-/.test(d.slice(colon + 1));
      });
      var tDecls = splitCssDeclarations(String(bts.titleCss || "")).filter(function (d) {
        var colon = d.indexOf(":");
        if (colon < 1) return false;
        var p = d.slice(0, colon).trim().toLowerCase();
        return !/^margin-top$/.test(p) || !/^\s*-/.test(d.slice(colon + 1));
      });
      var combined = cDecls.concat(tDecls).join("; ");
      var cssObj = parseReedenCss(combined);
      var bgImages = bts.backgroundImages && typeof bts.backgroundImages === "object" ? bts.backgroundImages : null;
      var urlM = (cssObj["background-image"] || "").match(/url\(\s*["']?([^"')]+)["']?\s*\)/i);
      var bgBytes = null, nsInfo = null;
      if (bgImages && urlM && typeof bgImages[urlM[1]] === "string" && bgImages[urlM[1]].length > 64) {
        var raw = decodeBase64Safe(bgImages[urlM[1]]);
        bgBytes = raw ? await gunzipBytes(raw) : null;
        if (bgBytes && bgBytes.length > 16) {
          var ext = detectImageExtension(bgBytes, "title.png");
          if (ext === "img") ext = "png";
          var dims = imageDimensions(bgBytes, ext, 0);
          var rawNs = cssObj["reeden-background-nine-slice"] || cssObj["--reeden-background-nine-slice"];
          var isVarNs = !cssObj["reeden-background-nine-slice"] && Boolean(cssObj["--reeden-background-nine-slice"]);
          var ns = rawNs ? parseReedenNineSlice(rawNs, dims.width, dims.height, isVarNs) : null;
          var scaleText = String(cssObj["reeden-background-nine-slice-scale"] || cssObj["--reeden-background-nine-slice-scale"] || "1").trim();
          var rawScale = number(parseFloat(scaleText), 1) / (/%$/.test(scaleText) ? 100 : 1);
          rawScale = Number.isFinite(rawScale) && rawScale > 0 ? Math.max(0.1, Math.min(5, rawScale)) : 1;
          var nsScale = rawScale;
          var contentSlice = reedenContentSlice(rawNs);
          if (contentSlice) nsScale /= Math.max(0.25, 1-contentSlice.npTop-contentSlice.npBottom);
          if (ns) nsInfo = { content: contentSlice, isBlock: true, npLeft: ns.npLeft, npTop: ns.npTop, npRight: ns.npRight, npBottom: ns.npBottom, imgW: dims.width, imgH: dims.height, scale: Math.max(0.1, Math.min(3, nsScale)), rawScale: rawScale };
        } else {
          bgBytes = null;
        }
      }
      return {
        rawCss: combined,
        bgBytes: bgBytes,
        nineSlice: nsInfo,
        isNumberTitle: bts.layout === "numberTitle" && typeof bts.numberCss === "string" && Boolean(bts.numberCss.trim()),
        containerCss: cDecls.join("; "),
        numberCss: String(bts.numberCss || ""),
        titleCss: tDecls.join("; ")
      };
    }
    var hasExplicitTitleHighlight = highlightRules.some(function (c) { return !c.off && c.scope === 1; });
    var dayBts = !hasExplicitTitleHighlight ? await extractBoundTitleForTemplate(daySchema) : { rawCss: "", bgBytes: null, nineSlice: null };
    var nightBts = !hasExplicitTitleHighlight ? await extractBoundTitleForTemplate(nightSchema) : { rawCss: "", bgBytes: null, nineSlice: null };
    function buildNumberTitleCss(bts, pal, style, layout) {
      var sz = style.titleSize || style.fontSize;
      if (!bts || !bts.isNumberTitle) return "";
      var cCss = sanitizeTemplateCss(bts.containerCss, pal, "", null, sz, "", false);
      var nCss = sanitizeTemplateCss(bts.numberCss, pal, "", null, sz, "", false);
      var tCss = sanitizeTemplateCss(bts.titleCss, pal, "", null, sz, "", false);
      var lines = [];
      var alignCenter = /text-align:\s*center/i.test(nCss) || /text-align:\s*center/i.test(tCss);
      var box = (layout.md3Split ? "margin: 0; " : "") + (alignCenter ? "text-align: center; " : "");
      lines.push(".cv-first .reader-chapter-title { " + box + cCss + " }");
      if (nCss) lines.push(".cv-first .reader-chapter-title .cv-title-num { display: inline-block; vertical-align: middle; margin-bottom: 0.35em; " + nCss + " }");
      if (tCss) lines.push(".cv-first .reader-chapter-title .cv-title-text { display: block; " + tCss + " }");
      return lines.join("\n");
    }
    var hasNumberTitle = Boolean((dayBts && dayBts.isNumberTitle) || (nightBts && nightBts.isNumberTitle));
    var numberTitleSpec = hasNumberTitle ? {
      dayCss: buildNumberTitleCss(dayBts.isNumberTitle ? dayBts : nightBts, dayPal, daySpec, dayLayout),
      nightCss: buildNumberTitleCss(nightBts.isNumberTitle ? nightBts : dayBts, nightPal, nightSpec, nightLayout)
    } : null;

    // The host supplies device-specific insets. Use the original margins here.
    function templateBar(layout, prefix, mode) {
      var physical = physicalLayoutFromReeden(layout), key = prefix.toLowerCase();
      var pad = reedenPaddingToArchive(Object.assign({}, layout, {useTopSafeArea:false, useBottomSafeArea:false}), physical.header.visible, physical.footer.visible)[key];
      var decorated = !!(mode.bgImage && /^(fill$|nineSlice:)/.test(mode.bgFit));
      var reserve = decorated && prefix === "Footer" && pad.top >= mode.fontSize*4 && pad.bottom < mode.fontSize && !layout.footerPaddingLeft && !layout.footerPaddingRight;
      if (reserve) {
        pad.left = mode.padLeft;
        pad.right = mode.padRight;
      }
      var activeSlots = slotNames.map(function(side){ return redSlot(layout,prefix,side); }).filter(function(s){return s.type && s.type !== "none";});
      var progressTrack = decorated && prefix==="Footer" && activeSlots.length===1 &&
        /^(?:pageInBookPercent|totalProgress)$/.test(activeSlots[0].type) && number(layout.footerPaddingLeft,0)<=2 && number(layout.footerPaddingRight,0)<=2 && pad.bottom < mode.fontSize;
      return {visible:physical[key].visible, top:pad.top, bottom:pad.bottom, leftPad:pad.left, rightPad:pad.right, progressTrack:progressTrack,
        tallHeader:decorated && prefix==="Header" && pad.top >= 3*mode.fontSize && layout.headerPaddingLeft > 100 &&
          activeSlots.length===1 && redSlot(layout,prefix,"Right").type==="bookName" ? Math.round(layout.headerPaddingLeft) : 0,
        scaleEdge:prefix==="Header" ? layout.useTopSafeArea===false : layout.useBottomSafeArea!==false && !reserve,
        edgeInset:decorated && physical[key].visible, artSpace:mode.bgImage && /^(fill$|nineSlice:)/.test(mode.bgFit) && !physical[key].visible ? Math.max(0,pad.top+pad.bottom) : 0,
        largeGap:decorated && prefix === "Header" && pad.bottom > mode.fontSize*4 && pad.top < mode.fontSize*3,
        reserve:reserve, headerGap:decorated && prefix === "Header" && pad.bottom > mode.fontSize*2,
        size:physical[key].fontSizeSp, slots:slotNames.map(function (side) { return redSlot(layout,prefix,side); })};
    }
    function modeBar(prefix) {
      var bar = templateBar(dayLayout,prefix,daySpec), dark = templateBar(nightLayout,prefix,nightSpec);
      if (JSON.stringify(bar) !== JSON.stringify(dark)) bar.night = dark;
      return bar;
    }
    var resultZip = await buildArchiveTemplateZip({
      name: name,
      description: "由 Reeden 主题转换的 Reading Archive 阅读模板（完整保留九宫格、渐变字、奇偶气泡与双模式）",
      progressLayers: [readerProgressLayers(dayLayout,daySchema),readerProgressLayers(nightLayout,nightSchema)],
      safeTop: dayLayout.useTopSafeArea !== false, safeBottom: dayLayout.useBottomSafeArea !== false,
      day: daySpec,
      night: nightSpec,
      dayTitleBgBytes: dayBts.bgBytes,
      nightTitleBgBytes: nightBts.bgBytes,
      dayTitleBuildCss: !hasNumberTitle && dayBts.rawCss ? function (vn) { return sanitizeTemplateCss(dayBts.rawCss, dayPal, vn, dayBts.nineSlice, daySpec.fontSize, ""); } : null,
      nightTitleBuildCss: !hasNumberTitle && nightBts.rawCss ? function (vn) { return sanitizeTemplateCss(nightBts.rawCss, nightPal, vn, nightBts.nineSlice, nightSpec.fontSize, ""); } : null,
      numberTitle: numberTitleSpec,
      header: modeBar("Header"),
      footer: modeBar("Footer"),
      highlightRules: highlightRules,
      warnings: warnings
    }, options);

    if (resultZip.ruleCount) warnings.push("已将 Reeden 的 " + resultZip.ruleCount + " 条高亮规则转换为 Archive 阅读模板样式" + (marks.richText ? "（含奇偶气泡/HTML 改写规则）" : "") + "。");
    if (marks.hasCustomFont || dayLayout.fontFamily || dayLayout.titleFontFamily) warnings.push("Reeden .red 包内不携带字体文件（reeden-font 为本机资源 ID），模板将使用系统衬线字体。");
    return resultZip;
  }
  async function buildArchiveTemplateFromMd3(parsedTheme, layoutParsed, fallbackName, warnings, options) {
    warnings = Array.isArray(warnings) ? warnings : [];
    var md3Cfg = parsedTheme && parsedTheme.manifest && parsedTheme.manifest.config || {};
    var cfg = layoutParsed ? layoutParsed.config : { name: fallbackName || "MD3 转换模板", bgStr: "#FFFFFF", bgType: 0, bgAlpha: 100, textSize: 17 };
    var phys = physicalLayoutFromArchive(cfg);
    var margins = archivePageInsets(cfg, phys.header.visible, phys.footer.visible);
    // A native header is below the system inset. In auto mode both
    // settings are kept so the template can update on a fullscreen change.
    var autoHeader = !!parsedTheme && Number(cfg.headerMode) === 0;
    if (parsedTheme && (Number(cfg.headerMode) === 1 || autoHeader)) {
      margins.useTopSafeArea = true;
      margins.header.top = number(cfg.headerPaddingTop, 0);
    }
    var baseSize = Math.max(10, number(cfg.textSize, 17));
    var titleAbs = md3AbsoluteTitleSize(cfg);
    var name = safeName(cfg.name || fallbackName || "MD3 转换模板");

    var dayBgRes = await findLayoutBackground(layoutParsed, false);
    var nightBgRes = await findLayoutBackground(layoutParsed, true);
    var dayBgHex = readerCssColor(cfg.bgStr, signedColorToHex(md3Cfg.themeBackgroundColor, "#FFFFFF"));
    var nightBgHex = readerCssColor(cfg.bgStrNight, signedColorToHex(md3Cfg.themeBackgroundColorNight, "#121212"));
    var dayText = readerCssColor(cfg.textColor, "#303030");
    var nightText = readerCssColor(cfg.textColorNight, "#CCCCCC");

    var fonts = [];
    var mainFontId = "";
    var fontIdByZipPath = Object.create(null);
    async function registerMd3Font(fontPathRef, labelHint) {
      // A structured import has already installed rule fonts via FontStore.
      // Generate the same CSS reference without another binary transfer.
      var nativeId = layoutParsed && layoutParsed.nativeFonts && layoutParsed.nativeFonts[fontPathRef];
      if (typeof nativeId === "string" && /^[a-f0-9]{64}$/.test(nativeId)) return nativeId;
      if (!fontPathRef || !layoutParsed || !layoutParsed.zip) return "";
      var found = resolveLayoutAsset(layoutParsed.zip, fontPathRef, layoutParsed.configPath);
      if (!found) { warnMissingLayoutAsset(warnings, true); return ""; }
      if (fontIdByZipPath[found]) return fontIdByZipPath[found];
      var bytes = await fileBytes(layoutParsed.zip, found);
      if (!bytes || bytes.length < 32) { warnMissingLayoutAsset(warnings, true); return ""; }
      var id = sha256Hex(bytes).toLowerCase();
      var extMatch = found.match(/\.([a-z0-9]+)$/i);
      var ext = extMatch ? extMatch[1].toLowerCase() : "ttf";
      fonts.push({ bytes: bytes, ext: ext, name: basename(found) || labelHint || "font" });
      fontIdByZipPath[found] = id;
      return id;
    }
    if (cfg.textFont) mainFontId = await registerMd3Font(cfg.textFont, name);
    var titleFontId = cfg.titleFont ? await registerMd3Font(cfg.titleFont, "title") : "";
    var headerFontId = await registerMd3Font(cfg.headerFont, "header");
    var footerFontId = cfg.applyHeaderStyle === true ? headerFontId : await registerMd3Font(cfg.footerFont, "footer");

    var readArtwork = ruleArtwork(layoutParsed, warnings, function (bytes, ext, dims) {
      return {bytes:bytes, ext:ext, dims:dims};
    });
    async function ruleImageParts(image, r, isTitleOnlyRule) {
      var imgBytes = image && image.bytes, imgExt = image ? image.ext : "png";
      var imgDims = image ? image.dims : {width:0, height:0};
      var nsInfo = (Number(r.bgImageFit) === 3 && imgDims.width > 0 && imgDims.height > 0)
        ? { npLeft: number(r.npLeft, 0.1), npTop: number(r.npTop, 0.1), npRight: number(r.npRight, 0.1), npBottom: number(r.npBottom, 0.1), rawScale:number(r.bgImageScale, 1), imgW: imgDims.width, imgH: imgDims.height, scale: Math.min(5, number(r.bgImageScale, 1) / Math.max(0.25, 1-number(r.npTop, 0.1)-number(r.npBottom, 0.1))) }
        : null;
      var canSliceInline = Boolean(!isTitleOnlyRule && nsInfo && (imgExt === "png" || (typeof document !== "undefined" && typeof document.createElement === "function")));
      var inline = null;
      if (canSliceInline) {
        var props = parseReedenCss(md3RuleCss(r,false,true,baseSize,true).join("; "));
        props["--md3-center-scale"] = number(r.bgImageScale,1);
        inline = await measuredInlineTemplateFrame(imgBytes,nsInfo,props,baseSize);
      }
      return { bytes:imgBytes, ext:imgExt, slice:nsInfo,
        frame:nsInfo, inline:inline, sides:inline && inline.sliceSides };
    }
    function styleFor(ruleItem, rFontId, art, isNightRule) {
      var nineSlice = art.frame, sliceSides = art.sides, bgFitMode = Number(ruleItem.bgImageFit);
      return function (varName) {
        var decls = md3RuleCss(ruleItem, isNightRule, Boolean(varName), baseSize,false,true);
        if (rFontId && !varName) decls.push('font-family: "legado-resource-' + rFontId + '", serif');
        if (varName) {
          if (!nineSlice) {
            var bgSize = bgFitMode === 1 ? "contain" : (bgFitMode === 2 ? "cover" : "100% 100%");
            decls.push("background-size: " + bgSize);
          }
          var sanitized = sanitizeTemplateCss(decls.join("; "), null, varName, nineSlice, baseSize, rFontId ? "legado-resource-" + rFontId : "", sliceSides ? "slice" : "");
          return sliceSides ? sanitized + "; " + art.inline.css + "; __CV_FRAME9_" + sliceSides.join("_") + "__" : sanitized;
        }
        var svg = markSvgBackground(ruleItem,isNightRule);
        if (svg) {
          decls = decls.filter(function (d) { return !/^text-(?:decoration|underline)/.test(d); });
          decls.push("background: " + svg, "-webkit-box-decoration-break: clone", "box-decoration-break: clone");
        }
        return decls.join("; ");
      };
    }

    var active = activeMd3Rules(cfg,true);
    var enabledList = options && options.includeHighlights === false ? [] : active.items;
    var originals = options && options.includeHighlights === false ? new Map() : await originalMarks(layoutParsed,enabledList,warnings,true), fromRed = [];
    var disabledCount = enabledList.filter(function (item) { return item.hr.enabled===false; }).length;
    var highlightRules = [];
    for (var ei = 0; ei < enabledList.length; ei += 1) {
      var r = enabledList[ei].hr;
      if (originals.has(r)) {
        var restored = originals.get(r);
        if (r.enabled === false && restored.rule.enabled) disabledCount--;
        fromRed.push(Object.assign({},restored,{id:"restored-"+ei}));
        highlightRules.push(null);
        continue;
      }
      var guarded = md3ParagraphSource(r);
      var pat = guarded ? guarded.pattern : String(r.pattern || "");
      var targetScope = Number(r.targetScope) || 0;
      var noPattern = !pat.trim() && targetScope !== 1;
      if (noPattern && r.enabled !== false) {
        disabledCount++;
        warnings.push("高亮规则 " + (ei+1) + " 缺少匹配词，已保留并停用。");
      }
      var ruleFontId = r.fontPath ? await registerMd3Font(r.fontPath, r.name || "rule_font") : "";
      var isTitleOnlyRule = targetScope === 1 && (!pat.trim() || /^(?:\(\?m\))?\^\.\+\$$/.test(pat.trim()));
      var artwork = await readArtwork(r);
      var wholeBlock = Boolean(guarded && guarded.block);
      var day = await ruleImageParts(artwork.day,r,isTitleOnlyRule || wholeBlock);
      var night = artwork.night === artwork.day ? day : await ruleImageParts(artwork.night,r,isTitleOnlyRule || wholeBlock);
      highlightRules.push({
        scope: targetScope,
        name: r.name, sample: r.sampleText,
        off:r.enabled === false || noPattern,
        inset: day.inline ? day.inline.inset : 0,
        nightInset: night.inline ? night.inline.inset : 0,
        titleOnly: isTitleOnlyRule,
        parity: guarded ? guarded.parity : "",
        blockParity: wholeBlock,
        pattern: pat,
        chapter: !guarded, terminalBreak: !guarded, lastWins:true,
        multiline: /^\(\?[isu]*m/.test(pat),
        replacement: "",
        dayImageBytes: day.bytes,
        dayImageExt: day.ext,
        daySlice: day.slice,
        nightImageBytes: night.bytes,
        nightImageExt: night.ext,
        nightSlice: night.slice,
        dayBuildCss: styleFor(r, ruleFontId, day, false),
        nightBuildCss: styleFor(r, ruleFontId, night, true)
      });
    }

    var spec = {
      name: name,
      nativeReader: Boolean(parsedTheme),
      justify: Boolean(parsedTheme && options && options.nativeSpacing && cfg.textBottomJustify !== false),
      description: parsedTheme ? "由 MD3 主题/排版转换的 Reading Archive 阅读模板" : "由 Archive 排版转换的阅读模板",
      titleSegments: parsedTheme && Number(cfg.titleMode) !== 2 ? md3TitleSegments(cfg, warnings) : null,
      safeTop: margins.useTopSafeArea, safeBottom: margins.useBottomSafeArea,
      mainFontId: mainFontId,
      titleFontId: titleFontId,
      headerFontId: headerFontId,
      footerFontId: footerFontId,
      fonts: fonts,
      day: {
        bgColor: dayBgHex,
        bgImage: dayBgRes && dayBgRes.bytes || null,
        bgFit: parsedTheme ? "fill" : "cover",
        bgOpacity: number(cfg.bgAlpha, 100) / 100,
        textColor: dayText,
        headerColor: readerCssColor(readerTipColor(cfg, "Header", false, parsedTheme ? readerArgb(cfg.textColor, "#FF303030") : null, parsedTheme), ""),
        footerColor: readerCssColor(readerTipColor(cfg, "Footer", false, parsedTheme ? readerArgb(cfg.textColor, "#FF303030") : null, parsedTheme), ""),
        accentColor: readerCssColor(cfg.textAccentColor, "#315F4C"),
        titleColor: cfg.titleColor ? readerCssColor(cfg.titleColor, dayText) : dayText,
        fontSize: baseSize,
        lineHeight: templateLineHeight(baseSize, phys),
        letterSpacingEm: preciseLayoutValue(phys.letterSpacingEm, 0),
        fontWeight: readerWeight(cfg.textBold, 400),
        italic: Boolean(cfg.textItalic),
        underline: cfg.underline ? (cfg.dottedLine ? "dashed" : "solid") : "",
        underlineHeight: number(cfg.underlineHeight, 1),
        underlineInk: cfg.underline ? readerCssColor(cfg.underlineColor, dayText) : "",
        underlineOffset: number(cfg.underlinePadding, 10) - 10,
        titleParagraphGap: preciseLayoutValue(nativeLineRatio * number(cfg.paragraphSpacing, 0) / 10, 0),
        titleSize: Math.max(8, Math.round(titleAbs)),
        titleLineHeight: parsedTheme ? preciseLayoutValue(nativeLineRatio * md3TitleLeading(cfg) / 10, 1.4)
          : templateLineHeight(baseSize, phys),
        titleWeight: readerWeight(cfg.titleBold, readerWeight(cfg.textBold, 400)),
        hiddenTitle: Number(cfg.titleMode) === 2,
        titleAlign: Number(cfg.titleMode) === 1 ? "center" : "left",
        titleTop: Math.max(0, number(cfg.titleTopSpacing, 0)),
        titleBottom: Math.max(0, number(cfg.titleBottomSpacing, 20)),
        paraSpacingPx: preciseLayoutValue(phys.paragraphEndExtraDp, 0),
        indent: readerIndent(reedenIndent(cfg.paragraphIndent)).length + "em",
        padTop: Math.max(0, Math.round(phys.bodyPaddingDp.top)),
        padRight: Math.max(0, Math.round(phys.bodyPaddingDp.right)),
        padBottom: Math.max(0, Math.round(phys.bodyPaddingDp.bottom)),
        padLeft: Math.max(0, Math.round(phys.bodyPaddingDp.left))
      },
      night: {
        bgColor: nightBgHex,
        bgImage: nightBgRes && nightBgRes.bytes || null,
        bgFit: parsedTheme ? "fill" : "cover",
        bgOpacity: number(cfg.bgAlphaNight ?? cfg.bgAlpha, 100) / 100,
        textColor: nightText,
        headerColor: readerCssColor(readerTipColor(cfg, "Header", true, parsedTheme ? readerArgb(cfg.textColorNight, "#FFCCCCCC") : null, parsedTheme), ""),
        footerColor: readerCssColor(readerTipColor(cfg, "Footer", true, parsedTheme ? readerArgb(cfg.textColorNight, "#FFCCCCCC") : null, parsedTheme), ""),
        underlineInk: cfg.underline ? readerCssColor(cfg.underlineColorNight, nightText) : "",
        accentColor: readerCssColor(cfg.textAccentColorNight, "#FE4D55"),
        titleColor: cfg.titleColorNight ? readerCssColor(cfg.titleColorNight, nightText) : nightText
      },
      header: {
        visible: phys.header.visible,
        autoHeader: autoHeader,
        divider: cfg.showHeaderLine === true,
        slots: slotNames.map(function (side) { return nativeSlot(cfg, "Header", side); }),
        top: Math.max(0, Math.round(margins.header.top)),
        bottom: Math.max(0, Math.round(margins.header.bottom)),
        leftPad: Math.max(0, Math.round(margins.header.left)),
        rightPad: Math.max(0, Math.round(margins.header.right)),
        size: number(cfg.headerFontSize, 12)
      },
      footer: {
        visible: phys.footer.visible,
        divider: cfg.showFooterLine == null ? Boolean(parsedTheme) : cfg.showFooterLine === true,
        slots: slotNames.map(function (side) { return nativeSlot(cfg, "Footer", side); }),
        top: Math.max(0, Math.round(margins.footer.top)),
        bottom: Math.max(0, Math.round(margins.footer.bottom)),
        leftPad: Math.max(0, Math.round(margins.footer.left)),
        rightPad: Math.max(0, Math.round(margins.footer.right)),
        size: number(cfg.applyHeaderStyle === true ? cfg.headerFontSize : cfg.footerFontSize, 12)
      },
      highlightRules: highlightRules,
      warnings: warnings
    };
    var selected = options && options.selectedMarks || [];
    if (selected.length || fromRed.length) {
      // Use the chosen layout's native typography and colour scheme. In
      // particular do not start from a default 17sp MD3 conversion.
      function palette(s) {
        return reedenHighlightPalette({},{textColor:s.textColor,primaryColor:s.accentColor,backgroundColor:s.bgColor},s === spec.night);
      }
      if (selected.length) {
        spec.name = options.groupName || name;
        spec.description = "由 Reeden 高亮规则生成的 Archive 阅读模板";
      }
      spec.night = Object.assign({},spec.day,spec.night);
      var layout = {lineSpacing:spec.day.lineHeight, paragraphSpacing:spec.day.paraSpacingPx};
      var extra = await reedenTemplateMarks({
        daySpec:spec.day,nightSpec:spec.night,dayLayout:layout,nightLayout:layout,
        dayPal:palette(spec.day),nightPal:palette(spec.night),selected:selected.concat(fromRed)
      }, warnings, options);
      if (!extra.rules.length) throw new Error("所选规则没有可用的匹配内容。");
      var cursor = selected.length;
      spec.highlightRules = extra.rules.slice(0,cursor).concat(highlightRules.map(function (rule) {
        return rule || extra.rules[cursor++];
      }));
      if (extra.hasCustomFont) warnings.push("部分规则引用 Reeden 本机字体，可在模板编辑器里为这些规则指定字体。");
      if (selected.length) warnings.push("已按原样式加入 " + selected.length + " 条 Reeden 高亮，可在模板编辑器继续调整。");
    }
    var resultZip = await buildArchiveTemplateZip(spec, options);
    if (highlightRules.length) warnings.push("已将 MD3 的 " + highlightRules.length + " 条高亮规则转换为 Archive 阅读模板样式（含九宫格、SVG 与夜间配色）。");
    if (resultZip.fontCount > 0) warnings.push("已随 Archive 阅读模板打包 " + resultZip.fontCount + " 个 MD3 字体文件（readerAssets/）。");
    if (disabledCount > 0) warnings.push("模板保留 " + disabledCount + " 条停用规则，可在编辑器修改后启用。");
    return resultZip;
  }
  async function convertArchiveToArchiveTemplate(appearanceInput, layoutInput, options) {
    if (!layoutInput) throw new Error("请添加包含 readConfig.json 的 Archive 排版包。");
    var warnings = [], parsed = await parseLayout(layoutInput, warnings);
    // Archive stores a title offset. The common template renderer takes absolute sizes.
    parsed.config = archiveReadConfigToMd3(parsed.config);
    var template = await buildArchiveTemplateFromMd3(null, parsed, "Archive", warnings, options);
    return {name:template.name, warnings:warnings, files:[{name:template.name+" Archive 阅读模板.zip",
      role:"Archive 阅读模板", bytes:template.bytes, mime:"application/zip"}]};
  }
  async function convertReadingoToArchiveTemplate(input, options) {
    return convertReadingoToArchive(input, Object.assign({}, options, { layoutMode:"template" }));
  }
  async function convertReedenToArchiveTemplate(input, options) {
    return convertReedenToArchive(input, Object.assign({}, options || {}, { layoutMode: "template" }));
  }
  async function convertMd3ToArchiveTemplate(themeInput, layoutInput, options) {
    return convertMd3ToArchive(themeInput, layoutInput, Object.assign({}, options || {}, { layoutMode: "template" }));
  }

  async function convertReedenToMd3(input, options) {
    var src = await loadReeden(input, options);
    /* YueMei: allow RED10 conversion */
    return md3FromSchemas(src, options, []);
  }
  async function md3FromSchemas(parsedReeden, options, warnings) {
    var includeHighlights = !(options && options.includeHighlights === false);
    var archiveResult = await archiveFromSchemas(parsedReeden, Object.assign({}, options, {md3Bridge:true}), warnings, true);
    var highlightWarnings = [];
    var md3Highlights = null;
    if (includeHighlights) {
      var dayMode = await loadReedenReaderMode(parsedReeden, false);
      var nightMode = await loadReedenReaderMode(parsedReeden, true);
      var primaryMode = dayMode && dayMode.schema ? dayMode : (nightMode || dayMode);
      var layoutName = safeName(primaryMode && primaryMode.schema && primaryMode.schema.name || parsedReeden.theme.name || "Reeden Reading Layout");
      var baseTextSize = reedenSize(primaryMode && primaryMode.layout || {});
      md3Highlights = await convertReedenHighlightRulesToMd3(parsedReeden, layoutName, baseTextSize, highlightWarnings, Object.assign({}, options, { nativeTitle:true, retainTemplateSource:true }));
    }
    var md3Result = await writeMd3(archiveResult.appearance, archiveResult.layout, { md3Bridge: true, md3Highlights: md3Highlights, layoutCalibration: options && options.layoutCalibration });
    md3Result.warnings = Array.from(new Set((archiveResult.warnings || []).concat(highlightWarnings).concat(md3Result.warnings || [])));
    return md3Result;
  }

  function paddingSummary(top, right, bottom, left) {
    return { top: number(top, 0), right: number(right, 0), bottom: number(bottom, 0), left: number(left, 0) };
  }
  function summarizeReedenLayout(layout) {
    if (!layout || !Object.keys(layout).length) return null;
    var physicalLayout = physicalLayoutFromReeden(layout);
    return {
      source: "Reeden", textSize: reedenSize(layout),
      titleSize: reedenSize(layout) + number(layout.txtTitleFontSizeDiff != null ? layout.txtTitleFontSizeDiff : layout.titleFontSizeDiff, 0),
      titleSizeDiff: number(layout.txtTitleFontSizeDiff != null ? layout.txtTitleFontSizeDiff : layout.titleFontSizeDiff, 0),
      letterSpacing: number(layout.letterSpacing, 0), letterSpacingUnit: "logical px", lineSpacing: number(layout.lineSpacing, 0), lineSpacingUnit: "logical px above font size",
      paragraphSpacing: number(layout.paragraphSpacing, 0), paragraphSpacingUnit: "logical px above font size at paragraph end", paragraphIndent: layout.paragraphIndent !== "none",
      bodyPadding: paddingSummary(layout.contentPaddingTop, layout.paddingRight, layout.contentPaddingBottom, layout.paddingLeft),
      headerPadding: paddingSummary(layout.headerPaddingTop, layout.headerPaddingRight, layout.headerPaddingBottom, layout.headerPaddingLeft),
      footerPadding: paddingSummary(layout.footerPaddingTop, layout.footerPaddingRight, layout.footerPaddingBottom, layout.footerPaddingLeft),
      normalLineExtraDp: preciseLayoutValue(physicalLayout.normalLineExtraDp, 0), paragraphEndExtraDp: preciseLayoutValue(physicalLayout.paragraphEndExtraDp, 0),
      headerVisible: physicalLayout.header.visible, headerReservedDp: preciseLayoutValue(physicalLayout.header.reservedDp, 0),
      footerVisible: physicalLayout.footer.visible, footerReservedDp: preciseLayoutValue(physicalLayout.footer.reservedDp, 0),
      pageAnimation: ({ simulation: "simulation", slide: "slide", scroll: "scroll", none: "none" })[layout.turnPageType] || layout.turnPageType || "default"
    };
  }
  function summarizeArchiveLayout(config, source) {
    if (!config) return null;
    var isMd3 = source === "MD3";
    var textSize = number(config.textSize, 17);
    var titleSizeDiff = isMd3 ? md3TitleSizeDiff(config) : archiveTitleSizeDiff(config);
    var physicalLayout = physicalLayoutFromArchive(config);
    return {
      source: source || "Archive", textSize: textSize, titleSize: isMd3 ? md3AbsoluteTitleSize(config) : textSize + titleSizeDiff, titleSizeDiff: titleSizeDiff,
      letterSpacing: number(config.letterSpacing, 0), letterSpacingUnit: "em (x text size)", lineSpacing: number(config.lineSpacingExtra, 0), lineSpacingUnit: "line-height / 10",
      paragraphSpacing: number(config.paragraphSpacing, 0), paragraphSpacingUnit: "line-height / 10", paragraphIndent: Boolean(config.paragraphIndent),
      bodyPadding: paddingSummary(config.paddingTop, config.paddingRight, config.paddingBottom, config.paddingLeft),
      headerPadding: paddingSummary(config.headerPaddingTop, config.headerPaddingRight, config.headerPaddingBottom, config.headerPaddingLeft),
      footerPadding: paddingSummary(config.footerPaddingTop, config.footerPaddingRight, config.footerPaddingBottom, config.footerPaddingLeft),
      normalLineExtraDp: preciseLayoutValue(physicalLayout.normalLineExtraDp, 0), paragraphEndExtraDp: preciseLayoutValue(physicalLayout.paragraphEndExtraDp, 0),
      headerVisible: physicalLayout.header.visible, headerReservedDp: preciseLayoutValue(physicalLayout.header.reservedDp, 0),
      footerVisible: physicalLayout.footer.visible, footerReservedDp: preciseLayoutValue(physicalLayout.footer.reservedDp, 0),
      pageAnimation: readerTurn(config, source === "MD3").replace("coverStack", "linkedCover")
    };
  }

  function summarizeReadingoLayout(config) {
    if (!config || !Object.keys(config).length) return null;
    var physicalLayout = physicalLayoutFromReadingo(config);
    return {
      source: "Readingo", textSize: number(config.fontSize, 17), titleSize: number(config.chapterTitleFontSize, number(config.fontSize,17)), titleSizeDiff: number(config.chapterTitleFontSize, number(config.fontSize,17))-number(config.fontSize,17),
      letterSpacing: number(config.charSpace, 1), letterSpacingUnit: "glyph width multiplier (1 = default)", lineSpacing: number(config.linePadding, 0), lineSpacingUnit: "dp",
      paragraphSpacing: number(config.paraPadding, 0), paragraphSpacingUnit: "dp", paragraphIndent: Boolean(readingoIndent(config.paragraphIndent)),
      bodyPadding: paddingSummary(config.topPadding, config.rightPadding, config.bottomPadding, config.leftPadding),
      headerPadding: paddingSummary(config.headerOffset, config.headerPaddingRight, 0, config.headerPaddingLeft),
      footerPadding: paddingSummary(0, config.footerPaddingRight, config.footerOffset, config.footerPaddingLeft),
      normalLineExtraDp: preciseLayoutValue(physicalLayout.normalLineExtraDp, 0), paragraphEndExtraDp: preciseLayoutValue(physicalLayout.paragraphEndExtraDp, 0),
      headerVisible: physicalLayout.header.visible, headerReservedDp: preciseLayoutValue(physicalLayout.header.reservedDp, 0),
      footerVisible: physicalLayout.footer.visible, footerReservedDp: preciseLayoutValue(physicalLayout.footer.reservedDp, 0),
      pageAnimation: "default"
    };
  }

  async function inspectReeden(input) {
    var parsed = await loadReeden(input);
    var entries = Object.keys(parsed.zip.files).filter(function (path) { return !parsed.zip.files[path].dir; });
    var modes = {};
    var layouts = {};
    for (var isNight of [false, true]) {
      var key = modeKey(isNight);
      var source = parsed.theme[key];
      var previewBytes = source ? await fileBytes(parsed.zip, key + "/theme_bg.img") : null;
      var readerMode = source ? await loadReedenReaderMode(parsed, isNight) : null;
      modes[key] = {
        present: Boolean(source), colors: source || {}, hasBackground: Boolean(previewBytes),
        preview: previewBytes ? { bytes: previewBytes, mime: imageMime(detectImageExtension(previewBytes, "theme_bg.img")) } : null
      };
      layouts[key] = { present: Boolean(readerMode && readerMode.schema), data: readerMode ? summarizeReedenLayout(readerMode.layout) : null };
    }
    var primary = modes.light.present ? modes.light : modes.dark;
    return {
      format: "Reeden .red", name: parsed.theme.name || "Unnamed Theme", resources: entries.length + " files",
      colors: primary.colors || {}, preview: primary.preview || null, modes: modes, layouts: layouts,
      privateFormat: Boolean(parsed.privateFormat), privateAssets: parsed.privateAssets || []
    };
  }

  async function inspectReadingo(input) {
    var parsed = await loadReadingo(input);
    var entries = Object.keys(parsed.zip.files).filter(function (path) { return !parsed.zip.files[path].dir; });
    var modes = {}; var layouts = {};
    for (var isNight of [false, true]) {
      var key = modeKey(isNight);
      var mode = await readingoModeInfo(parsed, isNight);
      var appBackground = mode.present ? await fileBytes(parsed.zip, mode.appBackgroundPath) : null;
      var readerBackground = mode.present ? await fileBytes(parsed.zip, mode.readerBackgroundPath) : null;
      var previewBytes = appBackground || readerBackground;
      var previewPath = appBackground ? mode.appBackgroundPath : mode.readerBackgroundPath;
      modes[key] = {
        present: mode.present,
        colors: { backgroundColor: mode.colors.background, foregroundColor: mode.colors.textPrimary, primaryColor: mode.colors.brand },
        hasBackground: Boolean(previewBytes),
        preview: previewBytes ? { bytes: previewBytes, mime: imageMime(detectImageExtension(previewBytes, previewPath)) } : null
      };
      layouts[key] = { present: Boolean(mode.readerConfig), data: summarizeReadingoLayout(mode.readerConfig) };
    }
    var primary = modes.light.present ? modes.light : modes.dark;
    return {
      format: parsed.metadata ? "Readingo .rgshare2" : "Readingo .rgshare",
      name: parsed.theme["1"] || parsed.theme.name || "Unnamed Theme", resources: entries.length + " files",
      colors: primary.colors || {}, preview: primary.preview || null, modes: modes, layouts: layouts
    };
  }

  async function inspectArchiveInputs(inputs) {
    var appearance = null; var layoutInput = null;
    for (var input of inputs) {
      var classified = await classifyArchiveInput(input);
      if (classified.type === "appearance") appearance = classified;
      if (classified.type === "layout") layoutInput = classified;
    }
    if (!appearance && !layoutInput) throw new Error("No Archive appearance or layout ZIP was recognized.");
    var name = "Archive Theme"; var resourceCount = 0; var layoutSummary = null;
    var modes = { light: { present: false, colors: {}, preview: null, hasBackground: false }, dark: { present: false, colors: {}, preview: null, hasBackground: false } };
    if (appearance) {
      var parsed = await parseAppearance(appearance);
      for (var isNight of [false, true]) {
        var key = modeKey(isNight);
        var component = componentOf(parsed, "THEME", isNight);
        if (!component || !component.config) continue;
        var config = component.config.config || component.config;
        if (name === "Archive Theme") name = config.themeName || parsed.appearance.name || name;
        var path = resolveComponentPath(component, config.backgroundImgPath);
        var bytes = await fileBytes(component.zip, path);
        modes[key] = {
          present: true,
          colors: { backgroundColor: config.backgroundColor, foregroundColor: config.uiFontColor || config.titleFontColor, primaryColor: config.primaryColor },
          hasBackground: Boolean(bytes), preview: bytes ? { bytes: bytes, mime: imageMime(detectImageExtension(bytes, path)) } : null
        };
      }
      resourceCount += Object.keys(appearance.zip.files).filter(function (path) { return !appearance.zip.files[path].dir; }).length;
    }
    if (layoutInput) {
      var parsedLayout = await parseLayout(layoutInput);
      if (!appearance) name = parsedLayout.config.name || name;
      layoutSummary = summarizeArchiveLayout(parsedLayout.config, "Archive");
      for (var layoutNight of [false, true]) {
        var layoutKey = modeKey(layoutNight);
        var layoutBackground = await findLayoutBackground(parsedLayout, layoutNight);
        if (!modes[layoutKey].preview && layoutBackground) {
          modes[layoutKey].preview = { bytes: layoutBackground.bytes, mime: imageMime(detectImageExtension(layoutBackground.bytes, layoutBackground.path)) };
          modes[layoutKey].hasBackground = true;
        }
      }
      resourceCount += Object.keys(layoutInput.zip.files).filter(function (path) { return !layoutInput.zip.files[path].dir; }).length;
    }
    var primary = modes.light.present ? modes.light : modes.dark;
    return {
      format: appearance && layoutInput ? "Archive Theme + Layout" : appearance ? "Archive Theme" : "Archive Layout",
      name: name, resources: resourceCount + " top-level files", colors: primary.colors || {}, preview: primary.preview || null,
      modes: modes, layouts: layoutSummary ? { shared: { present: true, data: layoutSummary } } : {}, hasAppearance: Boolean(appearance), hasLayout: Boolean(layoutInput)
    };
  }

  async function inspectMd3Inputs(inputs) {
    var themeInput = null; var layoutInput = null;
    for (var input of inputs) {
      var classified = await classifyArchiveInput(input);
      if (classified.type === "md3") themeInput = classified;
      if (classified.type === "layout") layoutInput = classified;
    }
    if (!themeInput && !layoutInput) throw new Error("No MD3 theme or layout ZIP was recognized.");
    var name = "MD3 Theme"; var resourceCount = 0; var layoutSummary = null;
    var modes = { light: { present: false, colors: {}, preview: null, hasBackground: false }, dark: { present: false, colors: {}, preview: null, hasBackground: false } };
    if (themeInput) {
      var parsed = await parseMd3Theme(themeInput);
      var config = parsed.manifest.config || {};
      var presence = parsed.manifest.modePresence || {};
      var themeMode = String(config.themeMode == null ? "0" : config.themeMode);
      var selectedRef = parsed.manifest.coverSelection && parsed.manifest.coverSelection.albumRef;
      var selectedAlbum = (parsed.manifest.coverAlbums || []).find(function (album) { return album.ref === selectedRef; }) || (parsed.manifest.coverAlbums || [])[0];
      name = parsed.manifest.name || selectedAlbum && selectedAlbum.name || name;
      for (var isNight of [false, true]) {
        var key = modeKey(isNight);
        var present = Object.prototype.hasOwnProperty.call(presence, key) ? Boolean(presence[key]) : (isNight ? themeMode !== "1" : themeMode !== "2");
        var backgroundPath = parsed.manifest.assets && (parsed.manifest.assets["background." + (isNight ? "dark" : "light")] || (isNight && parsed.manifest.assets["background.night"]));
        var bytes = present ? await fileBytes(parsed.zip, backgroundPath) : null;
        modes[key] = {
          present: present,
          colors: {
            backgroundColor: signedColorToHex(isNight ? config.themeBackgroundColorNight : config.themeBackgroundColor, isNight ? "#000000" : "#F2F3F5"),
            foregroundColor: signedColorToHex(isNight ? config.primaryTextColorNight : config.primaryTextColor, isNight ? "#FFFFFF" : "#000000"),
            primaryColor: signedColorToHex(isNight ? (config.cNPrimary || config.themeColorNight) : (config.cPrimary || config.themeColor), isNight ? "#F5F5F5" : "#315F4C")
          },
          hasBackground: Boolean(bytes), preview: bytes ? { bytes: bytes, mime: imageMime(detectImageExtension(bytes, backgroundPath)) } : null
        };
      }
      resourceCount += Object.keys(themeInput.zip.files).filter(function (path) { return !themeInput.zip.files[path].dir; }).length;
    }
    if (layoutInput) {
      var parsedLayout = await parseLayout(layoutInput);
      if (!themeInput) name = parsedLayout.config.name || name;
      layoutSummary = summarizeArchiveLayout(parsedLayout.config, "MD3");
      for (var layoutNight of [false, true]) {
        var layoutKey = modeKey(layoutNight);
        var layoutBackground = await findLayoutBackground(parsedLayout, layoutNight);
        if (!modes[layoutKey].preview && layoutBackground) {
          modes[layoutKey].preview = { bytes: layoutBackground.bytes, mime: imageMime(detectImageExtension(layoutBackground.bytes, layoutBackground.path)) };
          modes[layoutKey].hasBackground = true;
        }
      }
      resourceCount += Object.keys(layoutInput.zip.files).filter(function (path) { return !layoutInput.zip.files[path].dir; }).length;
    }
    var primary = modes.light.present ? modes.light : modes.dark;
    return {
      format: themeInput && layoutInput ? "MD3 Theme + Layout" : themeInput ? "MD3 Theme" : "MD3 Layout",
      name: name, resources: resourceCount + " files", colors: primary.colors || {}, preview: primary.preview || null,
      modes: modes, layouts: layoutSummary ? { shared: { present: true, data: layoutSummary } } : {}, hasTheme: Boolean(themeInput), hasLayout: Boolean(layoutInput)
    };
  }

  return {
    applyTemplateScheme: applyTemplateScheme, restoreTemplateScheme: restoreTemplateScheme,
    convertReedenHighlightBatch: convertReedenHighlightBatch,
    exportMd3HighlightGroup: exportMd3HighlightGroup,
    exportMd3HighlightZip: exportMd3HighlightZip,
    exportArchiveHighlightZip: exportArchiveHighlightZip,
    classifyArchiveInput: classifyArchiveInput,
    convertArchiveToArchiveTemplate: convertArchiveToArchiveTemplate,
    convertReadingoToArchiveTemplate: convertReadingoToArchiveTemplate,
    convertArchiveToMd3: convertArchiveToMd3,
    convertArchiveToReeden: convertArchiveToReeden,
    convertArchiveToReadingo: convertArchiveToReadingo,
    convertMd3ToArchive: convertMd3ToArchive,
    convertMd3ToArchiveTemplate: convertMd3ToArchiveTemplate,
    convertMd3ToReeden: convertMd3ToReeden,
    convertMd3ToReadingo: convertMd3ToReadingo,
    convertReadingoToArchive: convertReadingoToArchive,
    convertReadingoToMd3: convertReadingoToMd3,
    convertReadingoToReeden: convertReadingoToReeden,
    convertReedenToReeden: withRedKey(convertReedenToReeden),
    convertReedenToArchive: withRedKey(convertReedenToArchive),
    convertReedenToArchiveTemplate: withRedKey(convertReedenToArchiveTemplate),
    convertReedenToMd3: withRedKey(convertReedenToMd3),
    convertReedenToReadingo: withRedKey(convertReedenToReadingo),
    inspectArchiveInputs: inspectArchiveInputs,
    inspectMd3Inputs: inspectMd3Inputs,
    inspectReadingo: inspectReadingo,
    inspectReeden: inspectReeden,
    internals: {
      isMd3LayoutConfig: isMd3LayoutConfig,
      splitTitleCss: splitTitleCss, renderTitleParts: renderTitleParts, templateTitleSegments: templateTitleSegments, md3TitleSegments: md3TitleSegments,
      bindSlotValues: bindSlotValues,
      justifyReaderRows: justifyReaderRows, alignReaderHeading: alignReaderHeading, nativeHeadingCss: nativeHeadingCss,
      standaloneRuleTemplate: standaloneRuleTemplate,
      fragmentFrameCss:fragmentFrameCss, inlineTemplateFrame:inlineTemplateFrame, cardFrameMetrics:cardFrameMetrics,
      buildArchiveTemplateFromMd3: buildArchiveTemplateFromMd3, buildTemplateHighlightRuntimeJs: buildTemplateHighlightRuntimeJs, applyInlineRegex: applyInlineRegex, applyParagraphRule: applyParagraphRule, paintOrder:paintOrder, compileRuleRegex: compileRuleRegex, templatePattern: templatePattern, resetRuleDecorations: resetRuleDecorations, reserveInlineEnd: reserveInlineEnd, isReadingo2Bytes: isReadingo2Bytes, readingoHeader: readingoHeader, isReedenBytes: isReedenBytes, isPrivateReedenBytes: isPrivateReedenBytes, extractPrivateReedenAssets: extractPrivateReedenAssets, md5Hex: md5Hex, sha256Hex: sha256Hex, stripAlpha: stripAlpha, toArgb: toArgb, detectImageExtension: detectImageExtension,
      estimatedTextHeight: estimatedTextHeight, spacingScaleToExtra: spacingScaleToExtra, spacingExtraToScale: spacingExtraToScale,
      reedenLineSpacingToArchive: reedenLineSpacingToArchive, archiveLineSpacingToReeden: archiveLineSpacingToReeden,
      reedenParagraphSpacingToArchive: reedenParagraphSpacingToArchive, archiveParagraphSpacingToReeden: archiveParagraphSpacingToReeden,
      reedenPaddingToArchive: reedenPaddingToArchive, archivePaddingToReeden: archivePaddingToReeden,
      physicalLayoutFromArchive: physicalLayoutFromArchive, physicalLayoutFromReeden: physicalLayoutFromReeden, physicalLayoutFromReadingo: physicalLayoutFromReadingo,
      verticalPaddingForTarget: verticalPaddingForTarget,
      parseReedenCss: parseReedenCss, resolveReedenColor: resolveReedenColor, resolveReedenGradientColor: resolveReedenGradientColor, parseReedenNineSlice: parseReedenNineSlice, convertReedenHighlightRulesToMd3: convertReedenHighlightRulesToMd3,
      gzipBytes: gzipBytes, signedIntToCssColor: signedIntToCssColor, md3NineSliceToReeden: md3NineSliceToReeden, convertMd3HighlightRulesToReeden: convertMd3HighlightRulesToReeden,
      buildArchiveTemplateFromReeden: buildArchiveTemplateFromReeden, buildArchiveTemplateFromMd3: buildArchiveTemplateFromMd3, sanitizeTemplateCss: sanitizeTemplateCss, buildTemplateHighlightRuntimeJs: buildTemplateHighlightRuntimeJs,
      cropPngToRgbaInNode: cropPngToRgbaInNode, nineSliceRegions: nineSliceRegions, sliceTemplateImage: sliceTemplateImage
    }
  };
});
