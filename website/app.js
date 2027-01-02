(() => {
  const FALLBACK_VERSION = '2.6.1';
  const FALLBACK_APK_URL = 'https://github.com/Lee-Juntong/CrispType/releases/download/v2.6.1/CrispType-android-arm64-v2.6.1.apk';
  const LATEST_RELEASE_API = 'https://api.github.com/repos/Lee-Juntong/CrispType/releases/latest';
  const CACHE_KEY = 'crisptype_latest_release_v1';
  const CACHE_TTL_MS = 5 * 60 * 1000;

  const reducedMotionQuery = window.matchMedia('(prefers-reduced-motion: reduce)');
  const hoverPointerQuery = window.matchMedia('(hover: hover) and (pointer: fine)');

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

  // 1. Topbar scroll-progress hairline
  let scrollRaf = 0;
  const updateScrollProgress = () => {
    scrollRaf = 0;
    const max = Math.max(1, document.documentElement.scrollHeight - window.innerHeight);
    const p = Math.min(1, Math.max(0, window.scrollY / max));
    document.documentElement.style.setProperty('--scroll-p', p.toFixed(4));
  };

  const scheduleScrollProgress = () => {
    if (!scrollRaf) {
      scrollRaf = window.requestAnimationFrame(updateScrollProgress);
    }
  };

  window.addEventListener('scroll', scheduleScrollProgress, { passive: true });
  window.addEventListener('resize', scheduleScrollProgress, { passive: true });
  updateScrollProgress();

  // 2. Interactive Hero Workbench (cancelable decode + radial keycap stagger + waveform)
  const formatToday = () => {
    const d = new Date();
    const pad = (n) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
  };

  const DEMOS = {
    mixed: {
      status: 'Local sandbox: 0 B sent',
      waveLabel: 'mmap · O(log B)',
      listening: false,
      inLabel: 'Raw keystroke buffer',
      input: 'wojuedeneonjiashangastrahaoyong',
      inMeta: '56-char single-buffer CN + EN without mode switch',
      outLabel: 'Committed output',
      output: '我觉得Neon加上Astra好用',
      outMeta: 'Off-heap mmap lookup (1,840,046 ZH + 57,382 EN)',
      candidates: ['我觉得Neon加上Astra好用', '我觉得Neon', 'Astra'],
      traceHead: 'Lattice segmentation',
      trace: [
        ['wo juede', '我觉得'],
        ['neon', 'Neon'],
        ['jiashang', '加上'],
        ['astra', 'Astra'],
        ['haoyong', '好用'],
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
      inMeta: 'Safe recursive-descent evaluator',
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

  const GLYPHS = 'abcdefghijklmnopqrstuvwxyz0123456789';
  let decodeRaf = 0;
  let rippleTimers = [];
  let currentMode = 'mixed';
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
    if (reducedMotionQuery.matches || seqPaused || !latticeVisible) return;
    const seq = (DEMOS[currentMode] && DEMOS[currentMode].sequence) || [];
    if (!seq.length) return;
    seqIdx = 0;
    seqTimer = window.setInterval(() => {
      if (seqPaused || !latticeVisible || reducedMotionQuery.matches) {
        stopAmbientSequence();
        return;
      }
      keycaps.forEach((k) => k.classList.remove('is-pulse'));
      const kc = keycapByKey.get(seq[seqIdx % seq.length]);
      if (kc) kc.classList.add('is-pulse');
      seqIdx += 1;
    }, 220);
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

  const renderCandidates = (items) => {
    if (!elCandidates || !Array.isArray(items)) return;
    elCandidates.replaceChildren();
    items.forEach((label, idx) => {
      const chip = document.createElement('span');
      chip.className = idx === 0 ? 'candidate-chip candidate-chip--primary is-entering' : 'candidate-chip is-entering';
      chip.style.setProperty('--stagger-delay', `${idx * 35}ms`);
      const num = document.createElement('span');
      num.className = 'candidate-chip__idx';
      num.textContent = String(idx + 1);
      const text = document.createElement('span');
      text.textContent = label;
      chip.append(num, text);
      elCandidates.appendChild(chip);
    });
  };

  const renderTrace = (head, pairs) => {
    if (elTraceHead && head) elTraceHead.textContent = head;
    if (!elTrace || !Array.isArray(pairs)) return;
    elTrace.replaceChildren();
    pairs.forEach(([lhs, rhs], idx) => {
      const chip = document.createElement('span');
      chip.className = 'trace-chip is-entering';
      chip.style.setProperty('--stagger-delay', `${idx * 35}ms`);
      const left = document.createElement('span');
      left.textContent = lhs;
      const arrow = document.createElement('span');
      arrow.className = 'trace-chip__arrow';
      arrow.textContent = '→';
      const right = document.createElement('span');
      right.className = 'trace-chip__val';
      right.textContent = rhs;
      chip.append(left, arrow, right);
      elTrace.appendChild(chip);
    });
  };

  const triggerKeycapRipple = (originRow, originCol) => {
    if (reducedMotionQuery.matches || !keycaps.length) return;
    keycaps.forEach((kc) => {
      const r = Number(kc.dataset.row || 0);
      const c = Number(kc.dataset.col || 0);
      const dist = Math.hypot(r - originRow, c - originCol);
      const delay = Math.round(dist * 24);
      const onTimer = window.setTimeout(() => {
        kc.classList.add('is-ripple');
        const offTimer = window.setTimeout(() => {
          kc.classList.remove('is-ripple');
        }, 170);
        rippleTimers.push(offTimer);
      }, delay);
      rippleTimers.push(onTimer);
    });
  };

  const animateDecode = (inText, outText) => {
    if (!elIn || !elOut) return;
    if (reducedMotionQuery.matches) {
      elIn.textContent = inText;
      elOut.textContent = outText;
      return;
    }

    const inChars = Array.from(inText);
    const outChars = Array.from(outText);
    const start = performance.now();
    const duration = 260;

    const tick = (now) => {
      const progress = Math.min(1, (now - start) / duration);
      if (progress >= 1) {
        elIn.textContent = inText;
        elOut.textContent = outText;
        decodeRaf = 0;
        return;
      }

      const inRevealed = Math.floor(progress * inChars.length);
      const outRevealed = Math.floor(progress * outChars.length);

      elIn.textContent = inChars
        .map((ch, i) => (i <= inRevealed || ch === ' ' ? ch : GLYPHS[(i + Math.floor(now / 30)) % GLYPHS.length]))
        .join('');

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

  startAmbientSequence();

  buttons.forEach((btn, index) => {
    btn.addEventListener('click', () => setDemo(btn.dataset.demo, 0, index * 2.5 + 1));
  });

  keycaps.forEach((kc) => {
    kc.addEventListener('click', () => {
      cancelInFlightDemo();
      const row = Number(kc.dataset.row || 1);
      const col = Number(kc.dataset.col || 4.5);
      triggerKeycapRipple(row, col);
      if (kc.dataset.key === 'space') {
        const activeBtn = buttons.find((b) => b.getAttribute('aria-pressed') === 'true');
        const nextMode = activeBtn && activeBtn.dataset.demo === 'asr' ? 'mixed' : 'asr';
        setDemo(nextMode, row, col);
      }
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
  };

  asrFilterButtons.forEach((btn) => {
    btn.addEventListener('click', () => applyAsrFilter(btn.dataset.asrFilter));
  });

  // 4. Progressive Enhancement Reveals (never leaves sections stuck at opacity: 0)
  const revealNodes = [...document.querySelectorAll('[data-reveal]')];
  const revealAll = () => {
    revealNodes.forEach((el) => el.classList.add('is-visible'));
  };

  const revealHashTarget = () => {
    const hash = window.location.hash;
    if (!hash || hash === '#') return;
    const target = document.getElementById(hash.slice(1));
    if (!target) return;
    target.querySelectorAll('[data-reveal]').forEach((el) => el.classList.add('is-visible'));
    if (target.hasAttribute('data-reveal')) target.classList.add('is-visible');
  };

  if (!reducedMotionQuery.matches && 'IntersectionObserver' in window && revealNodes.length) {
    revealNodes.forEach((el) => {
      const rect = el.getBoundingClientRect();
      if (rect.top < window.innerHeight * 0.96) {
        el.classList.add('is-visible');
      }
    });
    document.documentElement.classList.add('js-motion');

    const observer = new IntersectionObserver(
      (entries) => {
        entries.forEach((entry) => {
          if (entry.isIntersecting) {
            entry.target.classList.add('is-visible');
            observer.unobserve(entry.target);
          }
        });
      },
      { threshold: 0.06, rootMargin: '0px 0px -16px 0px' }
    );

    revealNodes.forEach((el) => {
      if (!el.classList.contains('is-visible')) {
        observer.observe(el);
      }
    });

    window.addEventListener('hashchange', revealHashTarget);
    document.querySelectorAll('a[href^="#"]').forEach((link) => {
      link.addEventListener('click', () => {
        window.setTimeout(revealHashTarget, 40);
      });
    });

    // Non-intrusive safety fallback so crawlers/full-page captures never see hidden sections
    window.setTimeout(revealAll, 3500);

    // Tabular odometer count-up for [data-lexicon-total] on first scroll into view
    const lexiconEl = document.querySelector('[data-lexicon-total]');
    if (lexiconEl) {
      const targetNum = Number(String(lexiconEl.textContent || '').replace(/[^\d]/g, ''));
      if (targetNum > 0) {
        const countObserver = new IntersectionObserver(
          (entries) => {
            if (!entries[0].isIntersecting) return;
            countObserver.disconnect();
            const startTs = performance.now();
            const dur = 750;
            const step = (now) => {
              const t = Math.min(1, (now - startTs) / dur);
              const eased = t === 1 ? 1 : 1 - Math.pow(2, -10 * t);
              lexiconEl.textContent = Math.round(targetNum * eased).toLocaleString('en-US');
              if (t < 1) window.requestAnimationFrame(step);
              else lexiconEl.textContent = targetNum.toLocaleString('en-US');
            };
            window.requestAnimationFrame(step);
          },
          { threshold: 0.25 }
        );
        countObserver.observe(lexiconEl);
      }
    }
  } else {
    revealAll();
  }

  // 5. Subtle desktop pointer spotlight on elevated cards
  if (hoverPointerQuery.matches && !reducedMotionQuery.matches) {
    document.querySelectorAll('[data-spotlight]').forEach((card) => {
      let cardRaf = 0;
      card.addEventListener('pointermove', (e) => {
        if (cardRaf) return;
        const clientX = e.clientX;
        const clientY = e.clientY;
        cardRaf = window.requestAnimationFrame(() => {
          cardRaf = 0;
          const rect = card.getBoundingClientRect();
          card.style.setProperty('--mx', `${(clientX - rect.left).toFixed(1)}px`);
          card.style.setProperty('--my', `${(clientY - rect.top).toFixed(1)}px`);
        });
      });
    });
  }

  // 6. Copy SHA-256 buttons (supports static data-copy and live data-copy-target="apk-sha256")
  const bindCopy = (btn, getValue) => {
    btn.addEventListener('click', async () => {
      const value = String(getValue() || '').trim();
      if (!value) return;
      try {
        await navigator.clipboard.writeText(value);
        btn.textContent = 'Copied';
        btn.classList.add('is-copied');
        window.setTimeout(() => {
          btn.textContent = 'Copy';
          btn.classList.remove('is-copied');
        }, 1800);
      } catch {
        btn.textContent = 'Copy';
      }
    });
  };

  document.querySelectorAll('[data-copy]').forEach((btn) => {
    bindCopy(btn, () => btn.dataset.copy);
  });

  document.querySelectorAll('[data-copy-target="apk-sha256"]').forEach((btn) => {
    bindCopy(btn, () => {
      const el = document.querySelector('[data-apk-sha256]');
      return el ? el.textContent : '';
    });
  });
})();
