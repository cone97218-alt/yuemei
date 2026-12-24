// 主题转换的无界面宿主：原生层把输入文件放到 /convert-in/ 下，调用 runConvert / runInspectHighlights / runExportHighlights，
// 结果分块经 ConvertNative 回传。转换算法来自 theme-converter.js（与多向主题转换器 HTML 同源）。
(function () {
  'use strict';
  var C = window.ThemeConverter;
  var CHUNK = 3 * 256 * 1024; // 3 的倍数，分块 base64 拼起来仍是合法 base64
  var lastHighlightState = null;
  var inspectionVersion = 0;

  function b64(bytes) {
    var s = '';
    for (var i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
    return btoa(s);
  }

  function normalizeOptions(options) {
    var opts = (options && typeof options === 'object') ? options : {};
    return {
      layoutMode: opts.layoutMode === 'template' ? 'template' : 'config',
      templateScheme: opts.templateScheme === 'dark' || opts.templateScheme === 'light' ? opts.templateScheme : 'auto',
      nativeSpacing: opts.nativeSpacing !== false,
      includeHighlights: opts.includeHighlights !== false,
      exportFonts: opts.exportFonts === true,
      progressUrl: typeof opts.progressUrl === 'string' ? opts.progressUrl.trim() : '',
      progressSvg: typeof opts.progressSvg === 'string' ? opts.progressSvg : '',
      progressName: typeof opts.progressName === 'string' ? opts.progressName.trim() : '',
      password: typeof opts.password === 'string' ? opts.password : '',
      redKey: typeof opts.redKey === 'string' ? opts.redKey : '',
      privateMapping: opts.privateMapping && typeof opts.privateMapping === 'object' ? opts.privateMapping : null
    };
  }

  var M = {
    'RED>ARC': function (a, opts) {
      return opts.layoutMode === 'template'
        ? C.convertReedenToArchiveTemplate(a, opts)
        : C.convertReedenToArchive(a, opts);
    },
    'RED>RG': function (a, opts) { return C.convertReedenToReadingo(a, opts); },
    'RED>MD3': function (a, opts) { return C.convertReedenToMd3(a, opts); },
    'RG>RED': function (a, opts) { return C.convertReadingoToReeden(a, opts); },
    'RG>ARC': function (a, opts) {
      return opts.layoutMode === 'template'
        ? C.convertReadingoToArchiveTemplate(a, opts)
        : C.convertReadingoToArchive(a, opts);
    },
    'RG>MD3': function (a, opts) { return C.convertReadingoToMd3(a, opts); },
    'ARC>RED': function (t, l, opts) { return C.convertArchiveToReeden(t, l, opts); },
    'ARC>RG': function (t, l, opts) { return C.convertArchiveToReadingo(t, l, opts); },
    'ARC>MD3': function (t, l, opts) { return C.convertArchiveToMd3(t, l, opts); },
    'ARC>ARC': function (t, l, opts) {
      if (opts.layoutMode !== 'template') throw new Error('源文件与目标格式相同，请切换目标格式或勾选「阅读模板包」。');
      return C.convertArchiveToArchiveTemplate(t, l, opts);
    },
    'MD3>RED': function (t, l, opts) { return C.convertMd3ToReeden(t, l, opts); },
    'MD3>RG': function (t, l, opts) { return C.convertMd3ToReadingo(t, l, opts); },
    'MD3>ARC': function (t, l, opts) {
      return opts.layoutMode === 'template'
        ? C.convertMd3ToArchiveTemplate(t, l, opts)
        : C.convertMd3ToArchive(t, l, opts);
    }
  };

  async function buildDefaultTheme(sourceKind, layoutName) {
    var JSZip = window.JSZip;
    var z = new JSZip();
    var name = String(layoutName || '').trim() || '阅读排版';
    if (sourceKind === 'MD3') {
      z.file('manifest.json', JSON.stringify({ name: name, config: {}, assets: {} }));
      return { type: 'md3', zip: z };
    }
    var components = [];
    for (var i = 0; i < 2; i += 1) {
      var isNight = i === 1;
      var path = (isNight ? 'night' : 'day') + '.zip';
      var part = new JSZip();
      part.file('theme.json', JSON.stringify({ config: { themeName: name } }));
      z.file(path, await part.generateAsync({ type: 'uint8array' }));
      components.push({ path: path, isNight: isNight, type: 'THEME' });
    }
    z.file('appearance_kit.json', JSON.stringify({ name: name, components: components }));
    return { type: 'appearance', zip: z };
  }

  function findReadConfigEntry(zip) {
    var keys = Object.keys((zip && zip.files) || {});
    for (var i = 0; i < keys.length; i += 1) {
      var k = keys[i];
      if (!zip.files[k].dir && String(k).split('/').pop().toLowerCase() === 'readconfig.json') return k;
    }
    return null;
  }

  async function fetchBytes(url, label) {
    var res = await fetch(url);
    if (!res.ok) throw new Error(label || '读取输入文件失败');
    return new Uint8Array(await res.arrayBuffer());
  }

  async function streamAndFinish(job, source, target, inputBytes, files, warnings) {
    var N = window.ConvertNative;
    var outputBytes = 0;
    var jsonCount = 0;
    var imageCount = 0;
    var fontCount = 0;
    var navIconCount = 0;
    var hasSelectedIcons = false;
    var isEncryptedPackage = false;

    function classifyAssetPath(entryName) {
      var lower = String(entryName || '').toLowerCase();
      if (lower.endsWith('.json')) {
        jsonCount += 1;
      } else if (/\.(png|jpe?g|webp|svg|bmp|gif)$/.test(lower)) {
        imageCount += 1;
        if (/(ic_|nav|tab|bottom|bookshelf|explore|rss|mine|my_|discover|shelf|icon)/.test(lower)) {
          navIconCount += 1;
          if (/(select|active|checked|pressed|_s\.|on\.)/.test(lower)) {
            hasSelectedIcons = true;
          }
        }
      } else if (/\.(ttf|otf|woff2?|ttc)$/.test(lower)) {
        fontCount += 1;
      }
    }

    for (var i = 0; i < files.length; i += 1) {
      var bytes = files[i].bytes instanceof Uint8Array ? files[i].bytes : new Uint8Array(files[i].bytes);
      outputBytes += bytes.byteLength || 0;
      var outName = String(files[i].name || '');
      // Test the actual package. Both a plain ZIP and RGSHARE2 can use
      // the .rgshare suffix. RED 04 has a four-byte prefix before its ZIP.
      if (C.internals.isReadingo2Bytes(bytes)) isEncryptedPackage = true;
      var payload = bytes.length >= 6 && bytes[0] === 0x52 && bytes[1] === 0x45 && bytes[2] === 0x44 && bytes[3] === 4 ?
        bytes.subarray(4) : bytes;
      try {
        if (outName.toLowerCase().endsWith('.json') || outName.toLowerCase().endsWith('.txt')) {
          jsonCount += 1;
        } else if (payload.length >= 2 && payload[0] === 0x50 && payload[1] === 0x4B && window.JSZip) {
          var zip = await window.JSZip.loadAsync(payload);
          var libEntries = [];
          zip.forEach(function (relPath, entry) {
            if (!entry.dir) {
              classifyAssetPath(relPath);
              if (relPath === 'readerAssets/library.json') libEntries.push(entry);
            }
          });
          for (var li = 0; li < libEntries.length; li += 1) {
            try {
              var libObj = JSON.parse(await libEntries[li].async('string'));
              var libItems = libObj && (libObj.assets || libObj.items) || libObj;
              if (!Array.isArray(libItems)) continue;
              for (var lj = 0; lj < libItems.length; lj += 1) {
                // Hash-named entries in the reader store have no extension.
                var asset = libItems[lj];
                if (!asset || (asset.id && /\.[a-z0-9]+$/i.test(asset.id))) continue;
                if (asset.kind === 'font') fontCount += 1;
                if (asset.kind === 'image') imageCount += 1;
              }
            } catch (_) {}
          }
        } else {
          classifyAssetPath(outName);
        }
      } catch (_) {}
      N.begin(job, i, outName);
      for (var off = 0; off < bytes.length; off += CHUNK) N.chunk(job, i, b64(bytes.subarray(off, off + CHUNK)));
    }
    var report = {
      source: String(source || ''),
      target: String(target || ''),
      inputCount: files._inputCount != null ? files._inputCount : 1,
      inputBytes: inputBytes,
      outputCount: files.length,
      outputBytes: outputBytes,
      jsonCount: jsonCount,
      imageCount: imageCount,
      fontCount: fontCount,
      navIconCount: navIconCount,
      hasSelectedIcons: hasSelectedIcons,
      isEncryptedPackage: isEncryptedPackage
    };
    N.done(job, JSON.stringify({ warnings: warnings || [], report: report }));
  }

  window.runConvert = async function (job, source, target, urls, options) {
    var N = window.ConvertNative;
    try {
      var fn = M[source + '>' + target];
      if (!fn) throw new Error('暂不支持 ' + source + ' → ' + target);
      var opts = normalizeOptions(options);
      if (target === 'ARC' && opts.layoutMode === 'template') {
        if (!opts.progressSvg && opts.progressUrl) {
          var progRes = await fetch(opts.progressUrl);
          if (!progRes.ok) throw new Error('读取进度条文件失败');
          opts.progressSvg = await progRes.text();
        }
      } else {
        opts.progressSvg = '';
        opts.progressName = '';
      }
      var inputs = [];
      for (var ui = 0; ui < urls.length; ui += 1) {
        inputs.push(await fetchBytes(urls[ui], '读取输入文件失败'));
      }
      var inputBytes = 0;
      for (var k = 0; k < inputs.length; k += 1) inputBytes += inputs[k].byteLength || 0;

      var result;
      var layoutOnly = false;
      if ((source === 'ARC' || source === 'MD3') && inputs.length === 1) {
        var classified = await C.classifyArchiveInput(inputs[0]);
        if (classified.type === 'layout') {
          layoutOnly = true;
          var cfgPath = findReadConfigEntry(classified.zip);
          var cfg = cfgPath ? JSON.parse((await classified.zip.file(cfgPath).async('string')).replace(/^\uFEFF/, '')) : {};
          var layoutName = String((cfg && cfg.name) || '阅读排版');
          var themeArg = (source === 'ARC' && target === 'ARC' && opts.layoutMode === 'template')
            ? null
            : await buildDefaultTheme(source, layoutName);
          result = await fn(themeArg, classified, opts);
        } else {
          result = await fn(classified, null, opts);
        }
      } else {
        result = await fn.apply(null, inputs.concat([opts]));
      }

      var rawFiles = result.files || [];
      var files = (layoutOnly && rawFiles.length === 2 && (target === 'MD3' || target === 'ARC'))
        ? rawFiles.slice(1)
        : rawFiles;
      if (!files.length) throw new Error('转换器没有生成文件');
      files._inputCount = inputs.length;

      var warnings = Array.isArray(result.warnings) ? result.warnings.slice() : [];
      if (layoutOnly && (target === 'RED' || target === 'RG')) {
        warnings.unshift('源文件只有排版。应用外观使用默认值。');
      }
      await streamAndFinish(job, source, target, inputBytes, files, warnings);
    } catch (e) {
      N.fail(job, String((e && e.message) || e || '转换失败'));
    }
  };

  window.runInspectHighlights = async function (job, ruleFiles, layoutInfo) {
    var N = window.ConvertNative;
    // Native cancellation doesn't stop a fetch or a ZIP decode already running in WebView.
    var version = ++inspectionVersion;
    lastHighlightState = null;
    try {
      var list = Array.isArray(ruleFiles) ? ruleFiles : [];
      var layoutBytes = null;
      var baseConfig = null;
      var baseInfo = null;
      if (layoutInfo && layoutInfo.url) {
        layoutBytes = await fetchBytes(layoutInfo.url, '读取 MD3 排版 ZIP 失败');
        var parsed = await C.classifyArchiveInput(layoutBytes);
        var configPath = findReadConfigEntry(parsed.zip);
        if (parsed.type !== 'layout' || !configPath) {
          throw new Error('请选择 MD3 排版 ZIP，应用主题 ZIP 不适用。');
        }
        var cfg = JSON.parse((await parsed.zip.file(configPath).async('string')).replace(/^\uFEFF/, ''));
        if (!C.internals || !C.internals.isMd3LayoutConfig || !C.internals.isMd3LayoutConfig(cfg)) {
          throw new Error('需要 MD3 排版 ZIP，请检查文件格式。');
        }
        baseConfig = cfg;
        baseInfo = {
          fileName: String(layoutInfo.name || ''),
          layoutName: String(cfg.name || ''),
          textSize: Number(cfg.textSize) || 17,
          existingRuleCount: Array.isArray(cfg.highlightRules) ? cfg.highlightRules.length : 0
        };
      }

      var ruleInputs = [];
      var inputBytes = layoutBytes ? layoutBytes.byteLength : 0;
      for (var i = 0; i < list.length; i += 1) {
        var rf = list[i];
        var bytes = await fetchBytes(rf.url, '读取高亮规则文件失败: ' + (rf.name || ''));
        inputBytes += bytes.byteLength;
        ruleInputs.push({ name: String(rf.name || ('rules_' + (i + 1))), bytes: bytes });
      }

      var batch = ruleInputs.length
        ? await C.convertReedenHighlightBatch(ruleInputs, { targetLayout: baseConfig })
        : { items: [], sources: [], warnings: [] };

      if (version !== inspectionVersion) return N.fail(job, '已切换高亮文件');
      lastHighlightState = {
        batch: batch,
        layoutBytes: layoutBytes,
        inputBytes: inputBytes,
        inputCount: ruleInputs.length + (layoutBytes ? 1 : 0)
      };

      var mappedItems = (batch.items || []).map(function (it) {
        var r = it.rule || {};
        return {
          key: String(it.key || ''),
          name: String(r.name || ''),
          pattern: String(r.pattern || ''),
          targetScope: Number(r.targetScope) || 0,
          enabled: Boolean(r.enabled),
          canEnable: it.canEnable !== false,
          inlineFallback: !!it.inlineFallback,
          archiveEnabled: it.templateSource ? !!it.templateSource.enabled : !!r.enabled,
          archiveCanEnable: it.templateSource ? !!it.templateSource.canEnable : it.canEnable !== false,
          hasImage: Boolean(it.hasImage),
          sourceIndex: Number(it.sourceIndex) || 0,
          ruleIndex: Number(it.ruleIndex) || 0,
          centerTitleNineSlice: Boolean(it.centerTitleNineSlice),
          clampTitleTop: Boolean(it.clampTitleTop)
        };
      });

      N.jsonDone(job, JSON.stringify({
        baseInfo: baseInfo,
        sources: batch.sources || [],
        items: mappedItems,
        warnings: batch.warnings || []
      }));
    } catch (e) {
      N.fail(job, String((e && e.message) || e || '解析高亮规则失败'));
    }
  };

  window.runExportHighlights = async function (job, exportMode, selectedKeys, options) {
    var N = window.ConvertNative;
    try {
      var state = lastHighlightState;
      var batch = state && state.batch;
      if (!batch || !Array.isArray(batch.items) || !batch.items.length) {
        throw new Error('请先导入可转换的 Reeden 高亮规则。');
      }
      var selectedSet = new Set(Array.isArray(selectedKeys) ? selectedKeys : []);
      var selected = batch.items.filter(function (it) { return selectedSet.has(it.key); });
      if (!selected.length) throw new Error('请先选择高亮规则。');

      var opts = (options && typeof options === 'object') ? options : {};
      var groupName = String(opts.groupName || '').trim();
      if (!groupName) throw new Error('请填写组名。');

      var files;
      var warnings = [];
      var inputBytes = state.inputBytes;

      if (exportMode === 'archive') {
        var archiveFile = await C.exportArchiveHighlightZip(selected,{groupName:groupName,
          layoutZip:state.layoutBytes || null,enableSelected:opts.enableSelected === true});
        warnings = archiveFile.warnings || [];
        files = [archiveFile];
      } else if (exportMode === 'zip') {
        var zipFile = await C.exportMd3HighlightZip(selected, {
          groupName: groupName,
          layoutZip: state.layoutBytes || null,
          syncTitleAlignment: opts.syncTitleAlignment !== false,
          enableSelected: opts.enableSelected === true
        });
        warnings = Array.isArray(zipFile.warnings) ? zipFile.warnings : [];
        files = [zipFile];
      } else {
        var exported = C.exportMd3HighlightGroup(selected, {
          groupName: groupName,
          layoutName: String(opts.layoutName || '')
        });
        warnings = exported.warnings || [];
        var f = exported.files && exported.files[0];
        if (!f) throw new Error('未生成规则文件。');
        if (exportMode === 'txt') {
          f = Object.assign({}, f, {
            name: String(f.name || 'rules.json').replace(/\.json$/i, '.txt'),
            mime: 'text/plain'
          });
        }
        files = [f];
      }

      files._inputCount = state.inputCount;
      await streamAndFinish(job, 'RED', exportMode === 'archive' ? 'ARC' : 'MD3', inputBytes, files, warnings);
    } catch (e) {
      N.fail(job, String((e && e.message) || e || '导出高亮规则失败'));
    }
  };

  function inspectSafe(value, depth) {
    if (depth > 6 || value == null) return value;
    if (value instanceof Uint8Array) return { __bytes: value.length };
    if (typeof value === 'object') {
      var out = Array.isArray(value) ? [] : {};
      for (var k in value) {
        if (k === 'zip' || k === 'parsed' || k === 'bytes' || k === 'themeInput' || k === 'layoutInput') continue;
        if (k === 'preview' && value[k] && value[k].bytes) {
          var b = value[k].bytes;
          var u8 = b instanceof Uint8Array ? b : new Uint8Array(b);
          out.previewMime = value[k].mime || 'image/png';
          out.previewBase64 = u8.length <= 1048576 ? b64(u8) : '';
          continue;
        }
        out[k] = inspectSafe(value[k], depth + 1);
      }
      return out;
    }
    return value;
  }

  window.runInspect = async function (job, source, urls, options) {
    var N = window.ConvertNative;
    try {
      var inputs = [];
      for (var i = 0; i < urls.length; i += 1) inputs.push(await fetchBytes(urls[i], '读取输入文件失败'));
      var opts = normalizeOptions(options);
      var result;
      if (source === 'RED') result = await C.inspectReeden(inputs[0], opts);
      else if (source === 'RG') result = await C.inspectReadingo(inputs[0], opts);
      else if (source === 'ARC') result = await C.inspectArchiveInputs(inputs, opts);
      else if (source === 'MD3') result = await C.inspectMd3Inputs(inputs, opts);
      else throw new Error('暂不支持检查该格式');
      N.jsonDone(job, JSON.stringify(inspectSafe(result, 0)));
    } catch (e) {
      N.fail(job, String((e && e.message) || e || '检查失败'));
    }
  };

  window.__converterReady = !!(C && window.JSZip && window.ProgressSvg);
})();
