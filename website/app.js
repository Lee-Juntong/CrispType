(() => {
  const FALLBACK_VERSION = '2.6.0';
  const FALLBACK_APK_URL = 'https://github.com/Lee-Juntong/CrispType/releases/download/v2.6.0/CrispType-android-arm64-v2.6.0.apk';
  const LATEST_RELEASE_API = 'https://api.github.com/repos/Lee-Juntong/CrispType/releases/latest';
  const CACHE_KEY = 'crisptype_latest_release_v1';
  const CACHE_TTL_MS = 5 * 60 * 1000;

  // 0. Live GitHub Latest-Release Auto-Hydration (ensures download buttons ALWAYS target the newest APK release)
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
    document.querySelectorAll('[data-release-dl-short]').forEach((el) => {
      el.textContent = `Download v${ver}`;
    });
    document.querySelectorAll('[data-release-dl-full]').forEach((el) => {
      el.textContent = `Download v${ver} APK`;
    });
    document.querySelectorAll('[data-install-heading]').forEach((el) => {
      el.textContent = `Install v${ver} on Android`;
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

  // 1. Live interactive mapping examples (signature control)
  const formatToday = () => {
    const d = new Date();
    const pad = (n) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
  };

  const DEMOS = {
    mixed: {
      status: 'Local sandbox: 0 B sent',
      inLabel: 'Raw keystroke buffer',
      input: 'wojuedeneonjiashangastrahaoyong',
      inMeta: '56-char single-buffer CN + EN without mode switch',
      outLabel: 'Committed output',
      output: '我觉得Neon加上Astra好用',
      outMeta: 'Off-heap mmap lookup (1,840,035 ZH + 57,382 EN)',
    },
    asr: {
      status: 'Sherpa-ONNX local: 0 B sent',
      inLabel: '16 kHz offline speech stream',
      input: '嗯…那个明天下午两点，呃，开个评审会。',
      inMeta: 'Silero-VAD + SenseVoice INT8 (229 MB)',
      outLabel: 'Disfluency-cleaned chat output',
      output: '明天下午两点，开个评审会',
      outMeta: 'Filler + trailing-period strip in < 0.2 ms on device',
    },
    calc: {
      status: 'Inline BigDecimal parser: 0 B sent',
      inLabel: 'Expression in candidate bar',
      input: '=128*3.5',
      inMeta: 'Safe recursive-descent evaluator',
      outLabel: 'Exact candidate result',
      output: '448   |   128*3.5=448',
      outMeta: 'No trailing floating-point noise',
    },
    macro: {
      status: 'Dynamic candidate macro: 0 B sent',
      inLabel: 'Shortcut trigger',
      input: 'rq  /  nl  /  ts',
      inMeta: 'Date, Chinese Lunar calendar, Unix timestamp',
      outLabel: 'Generated candidate',
      output: formatToday(),
      outMeta: 'Computed locally from device clock',
    },
  };

  const buttons = [...document.querySelectorAll('[data-demo]')];
  const elStatus = document.getElementById('demo-status');
  const elInLabel = document.getElementById('demo-in-label');
  const elIn = document.getElementById('demo-in');
  const elInMeta = document.getElementById('demo-in-meta');
  const elOutLabel = document.getElementById('demo-out-label');
  const elOut = document.getElementById('demo-out');
  const elOutMeta = document.getElementById('demo-out-meta');

  const setDemo = (key) => {
    const d = DEMOS[key];
    if (!d) return;
    buttons.forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.demo === key)));
    if (elStatus) elStatus.textContent = d.status;
    if (elInLabel) elInLabel.textContent = d.inLabel;
    if (elIn) elIn.textContent = d.input;
    if (elInMeta) elInMeta.textContent = d.inMeta;
    if (elOutLabel) elOutLabel.textContent = d.outLabel;
    if (elOut) elOut.textContent = d.output;
    if (elOutMeta) elOutMeta.textContent = d.outMeta;
  };

  buttons.forEach((btn) => {
    btn.addEventListener('click', () => setDemo(btn.dataset.demo));
  });

  // 2. Copy SHA-256 button
  document.querySelectorAll('[data-copy]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const value = btn.dataset.copy;
      if (!value) return;
      try {
        await navigator.clipboard.writeText(value);
        btn.textContent = 'Copied';
        setTimeout(() => { btn.textContent = 'Copy'; }, 1800);
      } catch {
        btn.textContent = 'Copy';
      }
    });
  });

  // 3. Cobalt 8x16 generated ASCII field behind the hero (pauses off-screen, static under reduced motion)
  const canvas = document.getElementById('cobalt-field');
  if (!canvas) return;
  const ctx = canvas.getContext('2d');
  if (!ctx) return;

  const reduced = window.matchMedia('(prefers-reduced-motion: reduce)');
  const glyphs = ['.', ':', '-', '=', '+', '*', '#'];
  const cs = getComputedStyle(document.documentElement);
  const colors = [
    cs.getPropertyValue('--color-glyph-1').trim() || '#dce3ef',
    cs.getPropertyValue('--color-glyph-2').trim() || '#c1cde3',
    cs.getPropertyValue('--color-glyph-3').trim() || '#8ea6d8',
    cs.getPropertyValue('--color-glyph-4').trim() || '#587fd1',
  ];

  let w = 0;
  let h = 0;
  let visible = true;
  let rafId = 0;
  let lastFrame = 0;

  const resize = () => {
    const rect = canvas.getBoundingClientRect();
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    w = Math.max(1, Math.floor(rect.width));
    h = Math.max(1, Math.floor(rect.height));
    canvas.width = Math.floor(w * dpr);
    canvas.height = Math.floor(h * dpr);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.font = '11px "JetBrains Mono", ui-monospace, monospace';
    ctx.textBaseline = 'top';
  };

  const draw = (t) => {
    ctx.clearRect(0, 0, w, h);
    const cols = Math.ceil(w / 16);
    const rows = Math.ceil(h / 20);
    for (let r = 0; r < rows; r += 1) {
      const y = r * 20;
      for (let c = 0; c < cols; c += 1) {
        const x = c * 16;
        // Keep left hero headline zone quiet so no type sits on dense cells
        if (x < w * 0.44 && y > h * 0.14 && y < h * 0.86) continue;
        const wave = Math.sin(c * 0.22 + t * 0.0009) * Math.cos(r * 0.31 - t * 0.0006);
        const density = (wave + 1) * 0.5;
        if (density < 0.32) continue;
        const gi = Math.min(glyphs.length - 1, Math.floor((density - 0.32) / 0.12));
        const ci = Math.min(colors.length - 1, Math.floor((density - 0.32) / 0.22));
        ctx.fillStyle = colors[ci];
        ctx.fillText(glyphs[gi], x, y);
      }
    }
  };

  const loop = (now) => {
    if (!visible || reduced.matches) return;
    if (now - lastFrame >= 33) {
      lastFrame = now;
      draw(now);
    }
    rafId = requestAnimationFrame(loop);
  };

  resize();
  draw(0);

  if ('IntersectionObserver' in window) {
    new IntersectionObserver((entries) => {
      visible = entries[0].isIntersecting;
      if (visible && !reduced.matches) {
        cancelAnimationFrame(rafId);
        rafId = requestAnimationFrame(loop);
      }
    }).observe(canvas);
  }

  window.addEventListener('resize', () => {
    resize();
    draw(performance.now());
  });

  if (!reduced.matches) {
    rafId = requestAnimationFrame(loop);
  }
})();
