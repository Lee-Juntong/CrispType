(() => {
  const FALLBACK_VERSION = '2.6.1';
  const FALLBACK_APK_URL = 'https://github.com/Lee-Juntong/CrispType/releases/download/v2.6.1/CrispType-android-arm64-v2.6.1.apk';
  const LATEST_RELEASE_API = 'https://api.github.com/repos/Lee-Juntong/CrispType/releases/latest';
  const CACHE_KEY = 'crisptype_latest_release_v1';
  const CACHE_TTL_MS = 5 * 60 * 1000;

  const reducedMotionQuery = window.matchMedia('(prefers-reduced-motion: reduce)');

  // 0. Live GitHub Latest-Release Auto-Hydration
  const applyReleasePayload = (rel) => {
    if (!rel || typeof rel !== 'object') return;
    const rawTag = String(rel.tag_name || '').trim();
    if (!rawTag) return;
    const ver = rawTag.replace(/^v/i, '') || FALLBACK_VERSION;
    const assets = Array.isArray(rel.assets) ? rel.assets : [];
    const versionedAsset =
      assets.find((a) => a && typeof a.name === 'string' && a.name.endsWith('.apk') && !a.name.endsWith('-latest.apk')) ||
      assets.find((a) => a && typeof a.name === 'string' && a.name.endsWith('.apk'));

    const dlUrl = (versionedAsset && versionedAsset.browser_download_url) || FALLBACK_APK_URL;
    const notesUrl = rel.html_url || 'https://github.com/Lee-Juntong/CrispType/releases/latest';

    document.querySelectorAll('[data-download-apk]').forEach((el) => {
      el.setAttribute('href', dlUrl);
    });
    document.querySelectorAll('[data-release-notes]').forEach((el) => {
      el.setAttribute('href', notesUrl);
    });
    document.querySelectorAll('[data-release-badge]').forEach((el) => {
      el.textContent = `v${ver}`;
    });
    document.querySelectorAll('[data-release-dl-full]').forEach((el) => {
      const label = el.querySelector('span');
      if (label) {
        label.textContent = `Download v${ver} APK`;
      } else {
        el.textContent = `Download v${ver} APK`;
      }
    });

    if (versionedAsset) {
      const sizeMb = versionedAsset.size
        ? `${(Number(versionedAsset.size) / (1024 * 1024)).toFixed(1)} MB`
        : '';
      const artifactText = sizeMb ? `${versionedAsset.name} (${sizeMb})` : versionedAsset.name;
      document.querySelectorAll('[data-release-artifact]').forEach((el) => {
        el.textContent = artifactText;
      });
      if (typeof versionedAsset.digest === 'string' && versionedAsset.digest.startsWith('sha256:')) {
        const cleanSha = versionedAsset.digest.slice('sha256:'.length);
        if (cleanSha.length === 64) {
          document.querySelectorAll('[data-apk-sha256]').forEach((el) => {
            el.textContent = cleanSha;
          });
        }
      }
    }
  };

  const hydrateLatestRelease = async () => {
    try {
      const cachedRaw = sessionStorage.getItem(CACHE_KEY);
      if (cachedRaw) {
        const parsed = JSON.parse(cachedRaw);
        if (parsed && parsed.ts && Date.now() - parsed.ts < CACHE_TTL_MS && parsed.data) {
          applyReleasePayload(parsed.data);
          return;
        }
      }
    } catch {
      // ignore storage restrictions
    }

    try {
      const resp = await fetch(LATEST_RELEASE_API, {
        headers: { Accept: 'application/vnd.github+json' },
      });
      if (!resp.ok) return;
      const data = await resp.json();
      applyReleasePayload(data);
      try {
        sessionStorage.setItem(CACHE_KEY, JSON.stringify({ ts: Date.now(), data }));
      } catch {
        // ignore quota errors
      }
    } catch {
      // static HTML already carries CI-stamped latest release URLs
    }
  };

  hydrateLatestRelease();

  // 1. Anime.js-Style Continuous Scroll-Linked Choreography ("滑一点出一点")
  // Smooth damped interpolation driven directly by viewport scroll position.
  const rulerSecEl = document.getElementById('ruler-sec');
  const rulerYEl = document.getElementById('ruler-y');
  const navLinks = [...document.querySelectorAll('.nav-links a[data-nav]')];
  const trackedSections = ['top', 'boundary', 'features', 'asr', 'verify']
    .map((id, idx) => ({ id, idx, el: document.getElementById(id) }))
    .filter((s) => s.el);

  const lexiconEl = document.querySelector('[data-lexicon-total]');
  const lexiconTarget = lexiconEl
    ? parseInt((lexiconEl.textContent || '').replace(/[^\d]/g, ''), 10) || 1897417
    : 0;

  const scrubNodes = [...document.querySelectorAll('[data-scrub], [data-scrub-row]')].map((el) => ({
    el,
    isRow: el.hasAttribute('data-scrub-row'),
    isDraw: el.hasAttribute('data-scrub-draw'),
    order: Number(el.dataset.scrubOrder || 0),
    current: 1,
    target: 1,
  }));

  const clamp01 = (v) => (v < 0 ? 0 : v > 1 ? 1 : v);
  const easeOutQuad = (t) => 1 - (1 - t) * (1 - t);

  let scrubRaf = 0;

  const computeTargets = () => {
    const vh = Math.max(1, window.innerHeight);
    const maxScroll = Math.max(1, document.documentElement.scrollHeight - vh);
    const y = window.scrollY;
    const pageP = clamp01(y / maxScroll);
    document.documentElement.style.setProperty('--scroll-p', pageP.toFixed(4));

    if (rulerYEl) {
      rulerYEl.textContent = `Y ${String(Math.round(y)).padStart(4, '0')}`;
    }

    // Active section indicator in topbar + margin coordinate ruler
    let activeIdx = 0;
    let activeId = '';
    const probeY = y + vh * 0.36;
    trackedSections.forEach((sec) => {
      if (sec.el.offsetTop <= probeY) {
        activeIdx = sec.idx;
        activeId = sec.id;
      }
    });
    if (rulerSecEl) {
      rulerSecEl.textContent = `0${activeIdx}/04`;
    }
    navLinks.forEach((link) => {
      link.classList.toggle('is-current', link.dataset.nav === activeId);
    });

    if (reducedMotionQuery.matches) {
      scrubNodes.forEach((node) => {
        node.target = 1;
        node.current = 1;
        node.el.style.setProperty('--p', '1');
        if (node.isDraw) node.el.style.setProperty('--draw-p', '1');
      });
      if (lexiconEl && lexiconTarget) {
        lexiconEl.textContent = lexiconTarget.toLocaleString('en-US');
      }
      return;
    }

    // Near bottom of document, smoothly ramp remaining elements to 1 so nothing gets stranded
    const distFromBottom = maxScroll - y;
    const bottomBoost = distFromBottom < 140 ? clamp01(1 - distFromBottom / 140) : 0;

    scrubNodes.forEach((node) => {
      const rect = node.el.getBoundingClientRect();
      // Progressive scroll corridor ("滑一点出一点"): table rows already stagger naturally via rect.top
      const startY = node.isRow ? vh * 1.00 : vh * 0.98 - node.order * 28;
      const endY = node.isRow ? vh * 0.72 : vh * 0.48 - node.order * 28;
      const span = Math.max(160, startY - endY);
      const raw = clamp01((startY - rect.top) / span);
      node.target = Math.max(raw, bottomBoost);
    });
  };

  const renderScrubFrame = () => {
    scrubRaf = 0;
    let needsMore = false;

    scrubNodes.forEach((node) => {
      const diff = node.target - node.current;
      if (Math.abs(diff) > 0.002) {
        node.current += diff * 0.14;
        needsMore = true;
      } else {
        node.current = node.target;
      }
      const eased = easeOutQuad(clamp01(node.current));
      node.el.style.setProperty('--p', eased.toFixed(4));
      if (node.isDraw) {
        node.el.style.setProperty('--draw-p', eased.toFixed(4));
      }
    });

    // Scrub the 1,897,417 lexicon number continuously with its card's scroll progress
    if (lexiconEl && lexiconTarget) {
      const card = lexiconEl.closest('[data-scrub]');
      const cardNode = card ? scrubNodes.find((n) => n.el === card) : null;
      const p = cardNode ? easeOutQuad(clamp01(cardNode.current)) : 1;
      const displayVal = p >= 0.995 ? lexiconTarget : Math.round(lexiconTarget * p);
      lexiconEl.textContent = displayVal.toLocaleString('en-US');
    }

    if (needsMore) {
      scrubRaf = window.requestAnimationFrame(renderScrubFrame);
    }
  };

  const kickScrub = (snap = false) => {
    computeTargets();
    if (snap) {
      scrubNodes.forEach((node) => {
        node.current = node.target;
      });
    }
    if (!scrubRaf) {
      scrubRaf = window.requestAnimationFrame(renderScrubFrame);
    }
  };

  if (!reducedMotionQuery.matches) {
    document.documentElement.classList.add('has-scrub');
  }
  kickScrub(true);

  window.addEventListener('scroll', () => kickScrub(false), { passive: true });
  window.addEventListener('resize', () => kickScrub(false), { passive: true });

  // 2. Interactive Hero Workbench (Real On-Device Viterbi DP Mixed CN/EN Lattice + Live Keyboard)
  const formatToday = () => {
    const d = new Date();
    const pad = (n) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
  };

  // Load compiled on-device lexicon bundle (`website/assets/web_lexicon.js`)
  const WEB_LEX = window.__CRISPTYPE_LEXICON__ || { syls: [], zh: {}, en: {} };
  const ZH_MAP = WEB_LEX.zh || {};
  const EN_MAP = WEB_LEX.en || {};
  const SYL_SET = new Set(WEB_LEX.syls || []);

  // Precompute top single-char syllable by prefix (so mid-typing e.g. "yushuk" shows live candidates)
  const PREFIX_SYL = new Map();
  if (WEB_LEX.syls && WEB_LEX.syls.length) {
    WEB_LEX.syls.forEach((syl) => {
      const bucket = ZH_MAP[syl];
      if (!bucket || !bucket.length) return;
      const topWord = bucket[0];
      const topScore = Number(bucket[1] || 40);
      for (let len = 1; len < syl.length; len += 1) {
        const pref = syl.slice(0, len);
        const cur = PREFIX_SYL.get(pref);
        if (!cur || topScore > cur.score) {
          PREFIX_SYL.set(pref, { syl, word: topWord, score: topScore });
        }
      }
    });
  }

  // Split joined pinyin string into human-readable syllables for the trace readout (e.g. yushukeji -> "yu shu ke ji")
  const splitSyllablesForTrace = (joined) => {
    const n = joined.length;
    if (!n || SYL_SET.has(joined)) return joined;
    const dp = new Array(n + 1).fill(Infinity);
    const prev = new Array(n + 1).fill(-1);
    dp[0] = 0;
    for (let i = 0; i < n; i += 1) {
      if (dp[i] === Infinity) continue;
      for (let len = Math.min(6, n - i); len >= 1; len -= 1) {
        const sub = joined.slice(i, i + len);
        if (SYL_SET.has(sub) && dp[i] + 1 < dp[i + len]) {
          dp[i + len] = dp[i] + 1;
          prev[i + len] = i;
        }
      }
    }
    if (dp[n] === Infinity) return joined;
    const parts = [];
    for (let cur = n; cur > 0; cur = prev[cur]) {
      parts.push(joined.slice(prev[cur], cur));
    }
    return parts.reverse().join(' ');
  };

  // Safe recursive-descent arithmetic evaluator for "=128*3.5" inline math mode
  const evalInlineMath = (expr) => {
    const s = expr.replace(/\s+/g, '');
    if (!s || !/^[0-9+\-*/().]+$/.test(s)) return null;
    let pos = 0;
    const parseExpr = () => {
      let val = parseTerm();
      while (pos < s.length && (s[pos] === '+' || s[pos] === '-')) {
        const op = s[pos++];
        const rhs = parseTerm();
        val = op === '+' ? val + rhs : val - rhs;
      }
      return val;
    };
    const parseTerm = () => {
      let val = parseFactor();
      while (pos < s.length && (s[pos] === '*' || s[pos] === '/')) {
        const op = s[pos++];
        const rhs = parseFactor();
        if (op === '/' && rhs === 0) return NaN;
        val = op === '*' ? val * rhs : val / rhs;
      }
      return val;
    };
    const parseFactor = () => {
      if (s[pos] === '+') { pos++; return parseFactor(); }
      if (s[pos] === '-') { pos++; return -parseFactor(); }
      if (s[pos] === '(') {
        pos++;
        const val = parseExpr();
        if (s[pos] === ')') pos++;
        return val;
      }
      const start = pos;
      while (pos < s.length && ((s[pos] >= '0' && s[pos] <= '9') || s[pos] === '.')) pos++;
      if (start === pos) return NaN;
      return Number(s.slice(start, pos));
    };
    const res = parseExpr();
    if (pos !== s.length || !Number.isFinite(res)) return null;
    const rounded = Math.abs(res - Math.round(res)) < 1e-10 ? String(Math.round(res)) : String(Number(res.toFixed(6)));
    return rounded;
  };

  // Real Viterbi DP Bilingual Mixed-Lattice Decoder (runs 100% locally in < 0.5 ms)
  const decodeLiveBuffer = (raw) => {
    const trimmed = String(raw || '').trim();
    if (!trimmed) {
      return {
        output: 'Click keys or type Pinyin / English…',
        candidates: ['宇树科技', '我觉得Neon加上Astra好用', '轻言输入法'],
        traceHead: 'Live lattice buffer',
        trace: [['buffer', 'ready']],
      };
    }

    // 1. Inline math ("=128*3.5")
    if (trimmed.startsWith('=')) {
      const expr = trimmed.slice(1);
      const val = evalInlineMath(expr);
      if (val !== null) {
        return {
          output: `${val}   |   ${expr}=${val}`,
          candidates: [val, `${expr}=${val}`, trimmed],
          traceHead: 'Exact inline math evaluation',
          trace: [['expr', expr], ['result', val]],
        };
      }
      return {
        output: trimmed,
        candidates: [trimmed],
        traceHead: 'Inline math parser',
        trace: [['expr', expr || '…']],
      };
    }

    const clean = trimmed.toLowerCase().replace(/[^a-z0-9\s']/g, '');
    if (!clean) {
      return {
        output: trimmed,
        candidates: [trimmed],
        traceHead: 'Raw text',
        trace: [['raw', trimmed]],
      };
    }

    // 2. Dynamic date / lunar / timestamp macros
    if (clean === 'rq') {
      const today = formatToday();
      return {
        output: today,
        candidates: [today, today.replace(/-/g, '/'), '日期'],
        traceHead: 'Local clock macro',
        trace: [['rq', today]],
      };
    }
    if (clean === 'nl') {
      return {
        output: '农历腊月',
        candidates: ['农历腊月', '那里', '能力'],
        traceHead: 'Local lunar macro',
        trace: [['nl', '农历腊月']],
      };
    }
    if (clean === 'ts') {
      const ep = String(Math.floor(Date.now() / 1000));
      return {
        output: ep,
        candidates: [ep, '同时', '提示'],
        traceHead: 'Local Unix epoch macro',
        trace: [['ts', ep]],
      };
    }

    // Split by explicit spaces/apostrophes and decode each contiguous alphanumeric segment via Viterbi DP
    const chunks = clean.split(/[\s']+/).filter(Boolean);
    const allSegments = [];
    const altPaths = [];

    const decodeChunk = (s) => {
      const n = s.length;
      const bestScore = new Array(n + 1).fill(-1e9);
      const back = new Array(n + 1).fill(null);
      bestScore[0] = 0;

      const RARE_SYLS = new Set(['n', 'm', 'ng', 'hm', 'hng', 'lo', 'yo', 'ei', 'ou', 'ao', 'ai', 'er', 'a', 'e', 'o']);
      const STEP_PENALTY = 115;

      for (let i = 0; i < n; i += 1) {
        if (bestScore[i] <= -1e8) continue;
        const maxLen = Math.min(24, n - i);

        // (a) Chinese lexicon match (multi-char phrases + all 422 single-char syllables)
        for (let len = 1; len <= maxLen; len += 1) {
          const sub = s.slice(i, i + len);
          const bucket = ZH_MAP[sub];
          if (bucket && bucket.length >= 2) {
            const word = bucket[0];
            const freq = Number(bucket[1]);
            const isMulti = word.length > 1;
            const rarePen = !isMulti && RARE_SYLS.has(sub) ? 85 : 0;
            const edgeScore =
              -STEP_PENALTY + freq + len * 28 + (isMulti ? word.length * 36 : 0) - rarePen;
            const candScore = bestScore[i] + edgeScore;
            if (candScore > bestScore[i + len]) {
              bestScore[i + len] = candScore;
              back[i + len] = {
                from: i,
                raw: sub,
                label: isMulti ? splitSyllablesForTrace(sub) : sub,
                word,
                kind: 'zh',
                bucket,
              };
            }
          }

          // (b) Known English / 2026 tech-AI word match (len >= 2)
          if (len >= 2 && EN_MAP[sub]) {
            const enWord = EN_MAP[sub];
            // Reward known English/tech words enough to beat disconnected single chars,
            // while letting multi-char Chinese compounds (e.g. yushukeji) win cleanly.
            const enBonus = enWord !== sub ? 148 : 112;
            const edgeScore = -STEP_PENALTY + enBonus + len * 28;
            const candScore = bestScore[i] + edgeScore;
            if (candScore > bestScore[i + len]) {
              bestScore[i + len] = candScore;
              back[i + len] = {
                from: i,
                raw: sub,
                label: sub,
                word: enWord,
                kind: 'en',
                bucket: null,
              };
            }
          }
        }

        // (c) Incomplete trailing Pinyin prefix at end of buffer (smooth mid-typing preview)
        if (i < n && n - i <= 5) {
          const rem = s.slice(i);
          const prefHit = PREFIX_SYL.get(rem);
          if (prefHit) {
            const edgeScore = -STEP_PENALTY + prefHit.score * 0.55 + rem.length * 20;
            const candScore = bestScore[i] + edgeScore;
            if (candScore > bestScore[n]) {
              bestScore[n] = candScore;
              back[n] = {
                from: i,
                raw: rem,
                label: `${rem}…`,
                word: prefHit.word,
                kind: 'prefix',
                bucket: ZH_MAP[prefHit.syl] || null,
              };
            }
          }
        }

        // (d) Raw character fallback (only when no valid syllable or word covers s[i])
        const fbScore = bestScore[i] - STEP_PENALTY - 45;
        if (fbScore > bestScore[i + 1]) {
          bestScore[i + 1] = fbScore;
          back[i + 1] = {
            from: i,
            raw: s[i],
            label: s[i],
            word: s[i],
            kind: 'raw',
            bucket: null,
          };
        }
      }

      const segs = [];
      for (let cur = n; cur > 0 && back[cur]; cur = back[cur].from) {
        segs.push(back[cur]);
      }
      segs.reverse();

      // Merge adjacent raw chars for clean display
      const merged = [];
      segs.forEach((seg) => {
        const last = merged[merged.length - 1];
        if (seg.kind === 'raw' && last && last.kind === 'raw') {
          last.raw += seg.raw;
          last.label += seg.label;
          last.word += seg.word;
        } else {
          merged.push(seg);
        }
      });
      return merged;
    };

    chunks.forEach((chunk) => {
      const segs = decodeChunk(chunk);
      segs.forEach((seg) => allSegments.push(seg));
    });

    const topSentence = allSegments.map((s) => s.word).join('');

    // Build homophone / alternate candidate variants from segment buckets
    for (let idx = 0; idx < allSegments.length; idx += 1) {
      const seg = allSegments[idx];
      if (seg.bucket && seg.bucket.length >= 4) {
        for (let b = 2; b < Math.min(seg.bucket.length, 6); b += 2) {
          const altWord = seg.bucket[b];
          const variant = allSegments
            .map((s, j) => (j === idx ? altWord : s.word))
            .join('');
          if (variant !== topSentence) altPaths.push(variant);
        }
      }
    }

    // Also include first prefix phrase candidate (like real Android IME slot #2/#3)
    const prefixCands = [];
    if (allSegments.length > 1) {
      prefixCands.push(allSegments[0].word);
      if (allSegments.length > 2) {
        prefixCands.push(allSegments.slice(0, 2).map((s) => s.word).join(''));
      }
    } else if (chunks.length === 1 && chunks[0].length >= 4) {
      // Check if a meaningful prefix word exists (e.g. "yushukeji" -> "宇树")
      const full = chunks[0];
      for (let len = full.length - 2; len >= 2; len -= 1) {
        const sub = full.slice(0, len);
        const b = ZH_MAP[sub];
        if (b && b[0] && b[0].length >= 2 && b[0] !== topSentence) {
          prefixCands.push(b[0]);
          break;
        }
      }
    }

    const candidates = [...new Set([topSentence, ...altPaths, ...prefixCands, trimmed])].slice(0, 4);
    const trace = allSegments.slice(0, 6).map((s) => [s.label, s.word]);

    return {
      output: topSentence,
      candidates,
      traceHead: 'Live lattice segmentation',
      trace,
    };
  };

  const DEMOS = {
    mixed: {
      status: 'Local sandbox: 0 B sent',
      waveLabel: 'mmap · O(log B)',
      listening: false,
      inLabel: 'Raw keystroke buffer',
      input: 'wojuedeneonjiashangastrahaoyong',
      inMeta: 'Click keycaps or type directly (Pinyin, English, =math, rq/nl/ts)',
      outLabel: 'Committed output',
      output: '我觉得Neon加上Astra好用',
      outMeta: 'Web preview subset · Android app runs the full Off-heap mmap lookup (1,840,046 ZH + 57,382 EN), 420K bigrams & context LM',
      candidates: ['我觉得Neon加上Astra好用', '我觉得Neon', 'Astra'],
      traceHead: 'Lattice segmentation',
      trace: [
        ['wo jue de', '我觉得'],
        ['neon', 'Neon'],
        ['jia shang', '加上'],
        ['astra', 'Astra'],
        ['hao yong', '好用'],
      ],
      activeKeys: ['w', 'o', 'j', 'u', 'e', 'd', 'n', 'i', 'a', 's', 'h', 'g', 't', 'r', 'y'],
      sequence: ['w', 'o', 'j', 'u', 'e', 'd', 'e', 'n', 'e', 'o', 'n', 'a', 's', 't', 'r', 'a'],
    },
    asr: {
      status: 'Sherpa-ONNX local: 0 B sent',
      waveLabel: 'Voice VAD',
      listening: true,
      inLabel: '16 kHz offline speech stream',
      input: '嗯…那个明天下午两点，呃，开个评审会。',
      inMeta: 'Silero-VAD + SenseVoice INT8 (229 MB)',
      outLabel: 'Disfluency-cleaned chat output',
      output: '明天下午两点，开个评审会',
      outMeta: 'Filler + trailing-period strip in < 0.2 ms on device',
      candidates: ['明天下午两点，开个评审会', '明天下午两点开个评审会', '评审会'],
      traceHead: 'Post-ASR cleanup (< 0.2 ms)',
      trace: [
        ['嗯…那个', 'stripped'],
        ['呃，', 'stripped'],
        ['末尾。', 'trimmed'],
      ],
      activeKeys: ['space'],
      sequence: ['space'],
    },
    calc: {
      status: 'Inline BigDecimal parser: 0 B sent',
      waveLabel: 'BigDecimal',
      listening: false,
      inLabel: 'Expression in candidate bar',
      input: '=128*3.5',
      inMeta: 'Safe recursive-descent evaluator · try typing =256/8',
      outLabel: 'Exact candidate result',
      output: '448   |   128*3.5=448',
      outMeta: 'No trailing floating-point noise',
      candidates: ['448', '128*3.5=448', '=128*3.5'],
      traceHead: 'Exact AST evaluation',
      trace: [
        ['lhs', '128'],
        ['op', '×'],
        ['rhs', '3.5'],
        ['scale', '448'],
      ],
      activeKeys: ['c', 'a', 'l', 'space'],
      sequence: ['c', 'a', 'l', 'space'],
    },
    macro: {
      status: 'Dynamic candidate macro: 0 B sent',
      waveLabel: 'Local clock',
      listening: false,
      inLabel: 'Shortcut trigger',
      input: 'rq  /  nl  /  ts',
      inMeta: 'Date, Chinese Lunar calendar, Unix timestamp',
      outLabel: 'Generated candidate',
      output: formatToday(),
      outMeta: 'Computed locally from device clock',
      candidates: [formatToday(), '农历腊月', String(Math.floor(Date.now() / 1000))],
      traceHead: 'Zero-network triggers',
      trace: [
        ['rq', formatToday()],
        ['nl', '农历腊月'],
        ['ts', 'Unix epoch'],
      ],
      activeKeys: ['r', 'q', 'n', 'l', 't', 's'],
      sequence: ['r', 'q', 'n', 'l', 't', 's'],
    },
  };

  const buttons = [...document.querySelectorAll('[data-demo]')];
  const resetBtn = document.getElementById('demo-reset');
  const elStatus = document.getElementById('demo-status');
  const elWave = document.getElementById('demo-wave');
  const elWaveLabel = document.getElementById('demo-wave-label');
  const elInLabel = document.getElementById('demo-in-label');
  const elIn = document.getElementById('demo-in');
  const elInMeta = document.getElementById('demo-in-meta');
  const elOutLabel = document.getElementById('demo-out-label');
  const elOut = document.getElementById('demo-out');
  const elOutMeta = document.getElementById('demo-out-meta');
  const elCandidates = document.getElementById('demo-candidates');
  const elTraceHead = document.getElementById('demo-trace-head');
  const elTrace = document.getElementById('demo-trace');
  const elLattice = document.getElementById('keycap-lattice');
  const keycaps = [...document.querySelectorAll('.keycap[data-key]')];
  const keycapByKey = new Map(keycaps.map((kc) => [kc.dataset.key, kc]));

  const setInputDisplay = (val) => {
    if (!elIn) return;
    if ('value' in elIn) elIn.value = val;
    else elIn.textContent = val;
  };

  const GLYPHS = 'abcdefghijklmnopqrstuvwxyz0123456789';
  let decodeRaf = 0;
  let rippleTimers = [];
  let currentMode = 'mixed';
  let customTyping = false;
  let liveBuffer = '';
  let seqTimer = 0;
  let seqIdx = 0;
  let seqPaused = false;
  let latticeVisible = true;

  const stopAmbientSequence = () => {
    if (seqTimer) {
      window.clearInterval(seqTimer);
      seqTimer = 0;
    }
    keycaps.forEach((k) => k.classList.remove('is-pulse'));
  };

  const startAmbientSequence = () => {
    stopAmbientSequence();
    if (reducedMotionQuery.matches || seqPaused || !latticeVisible || customTyping) return;
    const seq = (DEMOS[currentMode] && DEMOS[currentMode].sequence) || [];
    if (!seq.length) return;
    seqIdx = 0;
    seqTimer = window.setInterval(() => {
      if (seqPaused || !latticeVisible || reducedMotionQuery.matches || customTyping) {
        stopAmbientSequence();
        return;
      }
      keycaps.forEach((k) => k.classList.remove('is-pulse'));
      const kc = keycapByKey.get(seq[seqIdx % seq.length]);
      if (kc) kc.classList.add('is-pulse');
      seqIdx += 1;
    }, 240);
  };

  const cancelInFlightDemo = () => {
    if (decodeRaf) {
      window.cancelAnimationFrame(decodeRaf);
      decodeRaf = 0;
    }
    if (rippleTimers.length) {
      rippleTimers.forEach((id) => window.clearTimeout(id));
      rippleTimers = [];
    }
    keycaps.forEach((k) => k.classList.remove('is-ripple', 'is-pulse'));
  };

  const flashCommitted = (text) => {
    if (!elOut) return;
    elOut.textContent = text;
    elOut.classList.add('is-committed');
    window.setTimeout(() => elOut.classList.remove('is-committed'), 260);
  };

  const renderCandidates = (items) => {
    if (!elCandidates || !Array.isArray(items)) return;
    elCandidates.replaceChildren();
    items.forEach((label, idx) => {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = idx === 0 ? 'candidate-btn candidate-btn--primary' : 'candidate-btn';
      const num = document.createElement('span');
      num.className = 'candidate-btn__idx';
      num.textContent = String(idx + 1);
      const text = document.createElement('span');
      text.textContent = label;
      btn.append(num, text);
      btn.addEventListener('click', () => {
        elCandidates.querySelectorAll('.candidate-btn').forEach((b) => {
          b.classList.remove('candidate-btn--primary');
        });
        btn.classList.add('candidate-btn--primary');
        flashCommitted(label);
      });
      elCandidates.appendChild(btn);
    });
  };

  const renderTrace = (head, pairs) => {
    if (elTraceHead && head) elTraceHead.textContent = head;
    if (!elTrace || !Array.isArray(pairs)) return;
    elTrace.replaceChildren();
    pairs.forEach(([lhs, rhs]) => {
      const token = document.createElement('span');
      token.className = 'trace-token';
      const left = document.createElement('span');
      left.textContent = lhs;
      const arrow = document.createElement('span');
      arrow.className = 'trace-token__arrow';
      arrow.textContent = '→';
      const right = document.createElement('span');
      right.className = 'trace-token__val';
      right.textContent = rhs;
      token.append(left, arrow, right);
      elTrace.appendChild(token);
    });
  };

  const triggerKeycapRipple = (originRow, originCol) => {
    if (reducedMotionQuery.matches || !keycaps.length) return;
    keycaps.forEach((kc) => {
      const r = Number(kc.dataset.row || 0);
      const c = Number(kc.dataset.col || 0);
      const dist = Math.hypot(r - originRow, c - originCol);
      const delay = Math.round(dist * 22);
      const onTimer = window.setTimeout(() => {
        kc.classList.add('is-ripple');
        const offTimer = window.setTimeout(() => {
          kc.classList.remove('is-ripple');
        }, 140);
        rippleTimers.push(offTimer);
      }, delay);
      rippleTimers.push(onTimer);
    });
  };

  const animateDecode = (inText, outText) => {
    if (!elIn || !elOut) return;
    if (reducedMotionQuery.matches) {
      setInputDisplay(inText);
      elOut.textContent = outText;
      return;
    }

    const inChars = Array.from(inText);
    const outChars = Array.from(outText);
    const start = performance.now();
    const duration = 240;

    const tick = (now) => {
      const progress = Math.min(1, (now - start) / duration);
      if (progress >= 1) {
        setInputDisplay(inText);
        elOut.textContent = outText;
        decodeRaf = 0;
        return;
      }

      const inRevealed = Math.floor(progress * inChars.length);
      const outRevealed = Math.floor(progress * outChars.length);

      setInputDisplay(
        inChars
          .map((ch, i) => (i <= inRevealed || ch === ' ' ? ch : GLYPHS[(i + Math.floor(now / 30)) % GLYPHS.length]))
          .join('')
      );

      elOut.textContent = outChars
        .map((ch, i) => (i <= outRevealed || ch === ' ' || ch === '|' ? ch : '·'))
        .join('');

      decodeRaf = window.requestAnimationFrame(tick);
    };

    decodeRaf = window.requestAnimationFrame(tick);
  };

  const setDemo = (key, originRow = 1, originCol = 4.5) => {
    const d = DEMOS[key];
    if (!d) return;
    currentMode = key;
    customTyping = false;
    liveBuffer = '';
    cancelInFlightDemo();

    buttons.forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.demo === key)));
    if (elStatus) elStatus.textContent = d.status;
    if (elWave) elWave.classList.toggle('is-listening', Boolean(d.listening));
    if (elWaveLabel) elWaveLabel.textContent = d.waveLabel;
    if (elInLabel) elInLabel.textContent = d.inLabel;
    if (elInMeta) elInMeta.textContent = d.inMeta;
    if (elOutLabel) elOutLabel.textContent = d.outLabel;
    if (elOutMeta) elOutMeta.textContent = d.outMeta;

    const activeSet = new Set(d.activeKeys || []);
    keycaps.forEach((kc) => {
      kc.classList.toggle('is-active', activeSet.has(kc.dataset.key));
    });

    renderCandidates(d.candidates);
    renderTrace(d.traceHead, d.trace);
    triggerKeycapRipple(originRow, originCol);
    animateDecode(d.input, d.output);
    startAmbientSequence();
  };

  const applyLiveTyping = (syncInputField = true) => {
    const decoded = decodeLiveBuffer(liveBuffer);
    if (syncInputField) setInputDisplay(liveBuffer);
    if (elOut) elOut.textContent = decoded.output;
    if (elInLabel) elInLabel.textContent = 'Live interactive keystroke buffer';
    if (elWave) elWave.classList.remove('is-listening');
    if (elWaveLabel) elWaveLabel.textContent = 'DP lattice · 0 B sent';
    if (elStatus) elStatus.textContent = 'Local sandbox: 0 B sent';
    if (elOutMeta) elOutMeta.textContent = 'Web preview (20K core + 2026 hotwords) · Android app unlocks the full 1.90M mmap lexicon, 420K bigrams & context LM';

    const used = new Set(liveBuffer.toLowerCase().split(''));
    keycaps.forEach((kc) => {
      kc.classList.toggle('is-active', used.has(kc.dataset.key));
    });

    renderCandidates(decoded.candidates);
    renderTrace(decoded.traceHead, decoded.trace);
  };

  if (elIn && 'value' in elIn) {
    elIn.addEventListener('focus', () => {
      seqPaused = true;
      stopAmbientSequence();
    });
    elIn.addEventListener('blur', () => {
      seqPaused = false;
      if (!customTyping) startAmbientSequence();
    });
    elIn.addEventListener('input', () => {
      cancelInFlightDemo();
      stopAmbientSequence();
      customTyping = true;
      liveBuffer = elIn.value.slice(0, 56);
      if (elIn.value !== liveBuffer) elIn.value = liveBuffer;
      applyLiveTyping(false);
      const lastChar = liveBuffer.slice(-1).toLowerCase();
      const kc = keycapByKey.get(lastChar);
      if (kc) {
        kc.classList.add('is-pulse');
        window.setTimeout(() => kc.classList.remove('is-pulse'), 130);
      }
    });
    elIn.addEventListener('keydown', (e) => {
      if (e.key === 'Enter') {
        e.preventDefault();
        const firstCand = elCandidates && elCandidates.querySelector('.candidate-btn span:last-child');
        if (firstCand) flashCommitted(firstCand.textContent);
      }
    });
  }

  if (elLattice) {
    elLattice.addEventListener('pointerenter', () => {
      seqPaused = true;
      stopAmbientSequence();
    });
    elLattice.addEventListener('pointerleave', () => {
      seqPaused = false;
      startAmbientSequence();
    });
    if ('IntersectionObserver' in window) {
      new IntersectionObserver((entries) => {
        latticeVisible = entries[0].isIntersecting;
        if (latticeVisible) startAmbientSequence();
        else stopAmbientSequence();
      }).observe(elLattice);
    }
  }

  // Wire initial preset candidate buttons immediately
  renderCandidates(DEMOS.mixed.candidates);
  startAmbientSequence();

  buttons.forEach((btn, index) => {
    btn.addEventListener('click', () => setDemo(btn.dataset.demo, 0, index * 2.5 + 1));
  });

  if (resetBtn) {
    resetBtn.addEventListener('click', () => setDemo(currentMode, 0, 5));
  }

  keycaps.forEach((kc) => {
    kc.addEventListener('click', () => {
      cancelInFlightDemo();
      stopAmbientSequence();
      const key = kc.dataset.key;
      const row = Number(kc.dataset.row || 1);
      const col = Number(kc.dataset.col || 4.5);

      if (key === 'space') {
        if (customTyping && liveBuffer) {
          const firstCand = elCandidates && elCandidates.querySelector('.candidate-btn span:last-child');
          if (firstCand) flashCommitted(firstCand.textContent);
          triggerKeycapRipple(row, col);
          return;
        }
        const nextMode = currentMode === 'asr' ? 'mixed' : 'asr';
        setDemo(nextMode, row, col);
        return;
      }

      if (key === 'backspace') {
        if (!customTyping) {
          customTyping = true;
          liveBuffer = (DEMOS[currentMode] && currentMode === 'mixed' ? DEMOS.mixed.input : 'yushukeji').slice(0, -1);
        } else {
          liveBuffer = liveBuffer.slice(0, -1);
        }
        applyLiveTyping();
        return;
      }

      // Any A–Z key types into the live bilingual buffer
      if (!customTyping) {
        customTyping = true;
        liveBuffer = '';
      }
      if (liveBuffer.length < 56) {
        liveBuffer += key;
      }
      applyLiveTyping();
      kc.classList.add('is-pulse');
      window.setTimeout(() => kc.classList.remove('is-pulse'), 130);
    });
  });

  // 3. Hardware tier filter on 7-tier offline speech table
  const asrFilterButtons = [...document.querySelectorAll('[data-asr-filter]')];
  const asrRows = [...document.querySelectorAll('[data-asr-tier]')];
  const asrCountEl = document.getElementById('asr-count');

  const applyAsrFilter = (tier) => {
    let visible = 0;
    asrRows.forEach((row) => {
      const show = tier === 'all' || row.dataset.asrTier === tier;
      row.hidden = !show;
      if (show) visible += 1;
    });
    asrFilterButtons.forEach((btn) => {
      btn.setAttribute('aria-pressed', String(btn.dataset.asrFilter === tier));
    });
    if (asrCountEl) {
      asrCountEl.textContent = `Showing ${visible} of ${asrRows.length} models`;
    }
    // Recompute scroll scrub positions after table height changes
    kickScrub(false);
  };

  asrFilterButtons.forEach((btn) => {
    btn.addEventListener('click', () => applyAsrFilter(btn.dataset.asrFilter));
  });

  // 4. Copy SHA-256 checksum buttons
  document.querySelectorAll('.copy-btn').forEach((btn) => {
    btn.addEventListener('click', async () => {
      let text = btn.dataset.copy || '';
      if (!text && btn.dataset.copyTarget === 'apk-sha256') {
        const el = document.querySelector('[data-apk-sha256]');
        text = el ? el.textContent.trim() : '';
      }
      if (!text) return;

      try {
        await navigator.clipboard.writeText(text);
        btn.textContent = 'Copied ✓';
        btn.classList.add('is-copied');
        window.setTimeout(() => {
          btn.textContent = 'Copy';
          btn.classList.remove('is-copied');
        }, 1800);
      } catch {
        // fallback selection if clipboard API is unavailable
        const range = document.createRange();
        const shaNode = btn.previousElementSibling;
        if (shaNode) {
          range.selectNodeContents(shaNode);
          const sel = window.getSelection();
          if (sel) {
            sel.removeAllRanges();
            sel.addRange(range);
          }
        }
      }
    });
  });
})();
