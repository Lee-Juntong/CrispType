(() => {
  const FALLBACK_VERSION = '2.6.0';
  const FALLBACK_APK_URL = 'https://github.com/Lee-Juntong/CrispType/releases/download/v2.6.0/CrispType-android-arm64-v2.6.0.apk';
  const LATEST_RELEASE_API = 'https://api.github.com/repos/Lee-Juntong/CrispType/releases/latest';
  const CACHE_KEY = 'crisptype_latest_release_v1';
  const CACHE_TTL_MS = 5 * 60 * 1000;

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

  // 1. Interactive engine showcase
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

  // 2. Copy SHA-256 buttons (supports static data-copy and live data-copy-target="apk-sha256")
  const bindCopy = (btn, getValue) => {
    btn.addEventListener('click', async () => {
      const value = String(getValue() || '').trim();
      if (!value) return;
      try {
        await navigator.clipboard.writeText(value);
        btn.textContent = 'Copied';
        setTimeout(() => { btn.textContent = 'Copy'; }, 1800);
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
