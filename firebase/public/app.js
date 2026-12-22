// LFly — site. No trackers, no cookies: only the public GitHub releases API to fill in the
// download links, and small animations that mirror the app (lyrics, transition editor).
(() => {
  const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
  const T = document.documentElement.lang === 'en' ? {
    version: 'Version',
    get: { windows: 'Download for Windows', mac: 'Download for Mac', linux: 'Download for Linux' },
    needs: { null: 'Android 8.0 or later · in-app updates', android: 'Android 8.0 or later · in-app updates',
      windows: 'Windows 10 and 11, 64-bit', mac: 'Apple chip, macOS 13.4 or later', linux: 'AppImage, x86-64' },
    noIphone: 'LFly is for Android and computers. There is no iPhone version.',
    lines: ['and the city slowly glows', 'we fly above the rooftops', 'every heartbeat takes us on', 'until the sun comes back'],
    song: ['We fly above the city tonight', 'with the lights all running beside us', 'and every heartbeat takes us on',
      'until the sun comes back', 'hold on to my hand, don’t look down', 'we are the rhythm that never stops'],
  } : {
    version: 'Versione',
    get: { windows: 'Scarica per Windows', mac: 'Scarica per Mac', linux: 'Scarica per Linux' },
    needs: { null: 'Android 8.0 o successivo · si aggiorna dall’app', android: 'Android 8.0 o successivo · si aggiorna dall’app',
      windows: 'Windows 10 e 11, 64 bit', mac: 'chip Apple, macOS 13.4 o successivo', linux: 'AppImage, x86-64' },
    noIphone: 'LFly è per Android e computer. Non c’è una versione per iPhone.',
    lines: ['e la città si accende piano', 'voliamo sopra i tetti blu', 'ogni battito ci porta via', 'fino a quando torna il sole'],
    song: ['Voliamo sopra la città stanotte', 'con le luci che ci corrono accanto', 'e ogni battito ci porta via',
      'fino a quando torna il sole', 'tienimi la mano, non guardare giù', 'siamo il ritmo che non si ferma più'],
  };

  // Nav glass once the page scrolls.
  const nav = document.getElementById('nav');
  const onScroll = () => nav.classList.toggle('scrolled', scrollY > 20);
  addEventListener('scroll', onScroll, { passive: true });
  onScroll();

  // Sections fade in as they arrive.
  const io = new IntersectionObserver(es => es.forEach(e => {
    if (e.isIntersecting) { e.target.classList.add('in'); io.unobserve(e.target); }
  }), { threshold: 0.12 });
  document.querySelectorAll('.reveal').forEach(el => io.observe(el));

  // ── Downloads: the right file for this device, from the latest releases ──
  // The page already links to the files of the last release known when it was published (see
  // build-site.py); GitHub's API only moves those links forward, so without it nothing breaks.
  const ua = navigator.userAgent;
  const ios = /iPhone|iPad|iPod/i.test(ua) || (/Macintosh/i.test(ua) && navigator.maxTouchPoints > 1);
  const os = ios ? null : /Android/i.test(ua) ? 'android' : /Windows/i.test(ua) ? 'windows'
    : /Macintosh|Mac OS X/i.test(ua) ? 'mac' : /Linux/i.test(ua) ? 'linux' : null;
  const $ = id => document.getElementById(id);
  if (os) document.querySelector(`.dl[data-os="${os}"]`)?.classList.add('mine');
  const hero = $('hero-download');
  const computer = os && os !== 'android';
  const heroNote = v => { $('hero-version').textContent = `${T.version} ${v} · ${T.needs[os]}`; };
  if (computer) {
    hero.textContent = T.get[os]; hero.href = '#download';
    heroNote($('dl-desktop-ver').textContent.replace(/^\D+/, ''));
  } else if (ios) {
    hero.href = '#download'; $('hero-version').textContent = T.noIphone;
  }

  fetch('https://api.github.com/repos/Marianusus/LFly/releases?per_page=30')
    .then(r => r.ok ? r.json() : Promise.reject(r.status))
    .then(all => {
      const list = all.filter(r => !r.draft && !r.prerelease)
        .sort((a, b) => b.tag_name.localeCompare(a.tag_name, 'en', { numeric: true }));
      // The newest release that has the file: one still uploading does not take a link away.
      const newest = (tag, file) => {
        for (const r of list) {
          const a = tag.test(r.tag_name) && r.assets.find(a => a.state === 'uploaded' && file.test(a.name));
          if (a) return { url: a.browser_download_url, v: r.tag_name.replace(/^\D+/, '') };
        }
      };
      const set = (id, tag, file) => { const f = newest(tag, file); if (f) $(id).href = f.url; return f; };
      const PHONE = /^v\d/, DESK = /^desktop-v\d/;
      const apk = set('dl-android', PHONE, /-arm64\.apk$/);
      set('dl-android-all', PHONE, /^LFly-v[\d.]+\.apk$/);
      if (apk) {
        $('dl-android-ver').textContent = `${T.version} ${apk.v}`;
        if (!computer && !ios) { hero.href = apk.url; heroNote(apk.v); }
      }
      const files = {
        windows: set('dl-windows', DESK, /-setup\.exe$/), mac: set('dl-mac', DESK, /\.dmg$/),
        linux: set('dl-linux', DESK, /\.AppImage$/),
      };
      if (files.windows) $('dl-desktop-ver').textContent = `${T.version} ${files.windows.v}`;
      if (computer && files[os]) heroNote(files[os].v);
    })
    .catch(() => { /* offline or rate limited: the page's own links stay */ });

  // ── Hero player: progress and a line of lyrics ──
  const lines = T.lines;
  const prog = document.getElementById('hero-progress');
  const time = document.getElementById('hero-time');
  const mini = document.getElementById('mini-lyric');
  let t0 = performance.now(), li = 0;
  const total = 221; // 3:41
  setInterval(() => {
    if (reduce) return;
    li = (li + 1) % lines.length;
    mini.classList.add('out');
    setTimeout(() => { mini.textContent = lines[li]; mini.classList.remove('out'); }, 450);
  }, 3200);

  // ── Lyrics demo: words light up as they are "sung" (original placeholder text) ──
  const song = T.song;
  const box = document.getElementById('lyrics-lines');
  const lineEls = song.map(text => {
    const el = document.createElement('p');
    el.className = 'line';
    text.split(' ').forEach(w => { const s = document.createElement('span'); s.className = 'w'; s.textContent = w; el.append(s); });
    box.append(el);
    return el;
  });
  const WORD_MS = 360, GAP_MS = 700;
  const timeline = []; // [lineIndex, start, end] per word
  let clock = 0;
  lineEls.forEach((el, i) => {
    const words = el.querySelectorAll('.w');
    words.forEach((w, j) => { timeline.push({ i, w, start: clock, end: clock + WORD_MS }); clock += WORD_MS; });
    clock += GAP_MS;
  });
  const LOOP = clock + 1200;
  const ease = x => 1 - Math.pow(1 - x, 3);
  let lastLine = -1;

  // ── Transition editor: two waveforms, crossfade curves, moving playhead ──
  const cv = document.getElementById('wave');
  const ctx = cv.getContext('2d');
  const W = cv.width, H = cv.height;
  const rnd = seed => () => (seed = (seed * 16807) % 2147483647) / 2147483647;
  const bars = 180;
  const mk = (seed, shape) => { const r = rnd(seed); return Array.from({ length: bars }, (_, k) => {
    const x = k / bars, beat = (k % 4 === 0) ? 1 : .7; return Math.min(1, (.35 + .65 * r()) * beat * shape(x)); }); };
  const A = mk(7, x => x < .55 ? 1 : Math.max(.15, 1 - (x - .55) * 1.9));
  const B = mk(11, x => x < .35 ? .25 + x : x < .45 ? .6 : 1);
  function drawWaves(ph) {
    ctx.clearRect(0, 0, W, H);
    const bw = W / bars, mid1 = H * .28, mid2 = H * .72, amp = H * .2;
    // mix region
    const x0 = W * .42, x1 = W * .72;
    const g = ctx.createLinearGradient(x0, 0, x1, 0);
    g.addColorStop(0, 'rgba(166,107,255,0)'); g.addColorStop(.5, 'rgba(166,107,255,.16)'); g.addColorStop(1, 'rgba(166,107,255,0)');
    ctx.fillStyle = g; ctx.fillRect(x0, 0, x1 - x0, H);
    for (let k = 0; k < bars; k++) {
      const x = k * bw, played = x / W < ph;
      ctx.fillStyle = played ? 'rgba(255,107,154,.95)' : 'rgba(255,107,154,.45)';
      const a = A[k] * amp; ctx.fillRect(x + 1, mid1 - a, bw - 2, a * 2);
      ctx.fillStyle = played ? 'rgba(107,255,216,.95)' : 'rgba(107,255,216,.4)';
      const b = B[k] * amp; ctx.fillRect(x + 1, mid2 - b, bw - 2, b * 2);
    }
    // bar lines every 8 bars
    ctx.strokeStyle = 'rgba(255,255,255,.07)'; ctx.lineWidth = 2;
    for (let k = 0; k <= bars; k += 16) { ctx.beginPath(); ctx.moveTo(k * bw, 0); ctx.lineTo(k * bw, H); ctx.stroke(); }
    // volume curves
    const curve = (color, up) => {
      ctx.strokeStyle = color; ctx.lineWidth = 4; ctx.beginPath();
      for (let x = 0; x <= W; x += 6) {
        const u = Math.min(1, Math.max(0, (x - x0) / (x1 - x0)));
        const v = up ? Math.sin(u * Math.PI / 2) : Math.cos(u * Math.PI / 2);
        const y = H - 14 - v * (H - 28);
        x ? ctx.lineTo(x, y) : ctx.moveTo(x, y);
      }
      ctx.stroke();
    };
    curve('rgba(255,107,154,.9)', false); curve('rgba(107,255,216,.9)', true);
  }
  const playhead = document.getElementById('playhead');
  const EDIT_LOOP = 9000;
  // The canvas is redrawn only while it can be seen.
  let editorSeen = true;
  new IntersectionObserver(es => { editorSeen = es[es.length - 1].isIntersecting; }).observe(cv);

  function frame(now) {
    const t = reduce ? 4000 : now - t0; // reduced motion: one still frame, mid-song and mid-mix
    // hero progress
    const p = (72 + (t / 1000)) % total;
    prog.style.width = `${(p / total) * 100}%`;
    time.textContent = `${Math.floor(p / 60)}:${String(Math.floor(p % 60)).padStart(2, '0')}`;

    // lyrics
    const lt = t % LOOP;
    let current = 0;
    for (const s of timeline) {
      if (lt >= s.start) current = s.i;
      const x = Math.min(1, Math.max(0, (lt - s.start) / (s.end - s.start)));
      s.w.style.setProperty('--p', `${(ease(x) * 118 - 18).toFixed(1)}%`);
      s.w.classList.toggle('sung', x > 0 && x < 1.2 && lt < s.end + 260);
    }
    if (current !== lastLine) {
      lineEls.forEach((el, i) => { el.classList.toggle('active', i === current); el.classList.toggle('past', i < current); });
      const off = lineEls[current].offsetTop - lineEls[0].offsetTop;
      box.style.transform = `translateY(${-off}px)`;
      lastLine = current;
    }

    // editor
    const ph = (t % EDIT_LOOP) / EDIT_LOOP;
    if (editorSeen) drawWaves(ph);
    playhead.style.left = `${ph * 100}%`;

    if (!reduce) requestAnimationFrame(frame);
  }
  requestAnimationFrame(frame);
})();
