(() => {
  "use strict";
  const topFrame = window === window.top;
  let port;
  let sniffing = false;
  browser.runtime.sendMessage({kind:"sniffState"}).then(value => { sniffing = value === true; }).catch(() => {});
  let active = true;
  let retryTimer;
  let retries = 0;
  let lastSample = "";
  let lastSent = 0;
  const played = new WeakMap();
  const observedRoots = new WeakSet();
  const encryptedMedia = new WeakSet();
  const documentKey = Array.from(crypto.getRandomValues(new Uint32Array(4))).join("-");
  let playerCount = 0;
  let players = new Map();
  let qualitySwitch;

  function sample(media) {
    const ready = media.readyState > 0 && !media.error && Boolean(media.currentSrc);
    return {src: (media.currentSrc || media.src || "").slice(0, 4097),
      audio: media.localName === "audio", playing: !media.paused && !media.ended,
      ready, mime: ready ? declaredSourceMime(media) : "",
      duration: Number.isFinite(media.duration) && media.duration > 0 ? media.duration : 0,
      height: media.videoHeight || 0,
      encrypted: encryptedMedia.has(media) || Boolean(media.mediaKeys)};
  }

  function declaredSourceMime(media) {
    if (media.srcObject || media.hasAttribute("src")) return "";
    const current = publicMediaUrl(media.currentSrc);
    if (!current) return "";
    const sources = media.children;
    let mime = null;
    for (let index = 0; index < Math.min(sources.length, 24); index++) {
      const source = sources[index];
      if (source.localName === "source" && publicMediaUrl(source.src)?.href === current.href) {
        const declared = (source.type || "").slice(0, 128).split(";", 1)[0].trim().toLowerCase();
        if (mime !== null && mime !== declared) return "";
        mime = declared;
      }
    }
    return mime || "";
  }

  function report(event) {
    if (!event.isTrusted || !(event.target instanceof HTMLMediaElement)) return;
    if (event.type === "playing") played.set(event.target, Date.now());
    if (event.type === "encrypted") encryptedMedia.add(event.target);
    if (!sniffing) return;
    const current = sample(event.target);
    const key = JSON.stringify(current);
    const now = Date.now();
    if (!current.encrypted && (key === lastSample || now - lastSent < 120)) return;
    lastSample = key;
    lastSent = now;
    browser.runtime.sendMessage({kind: "player", page: location.href, sample: current}).catch(() => {});
  }

  function state(media, id) {
    const livePosition = findLivePosition(media);
    return {id, playing: !media.paused && !media.ended, video: media.localName === "video",
      playedAt: played.get(media) || 0, rate: media.playbackRate, muted: media.muted, seekable: media.seekable.length > 0,
      position: media.currentTime, duration: Number.isFinite(media.duration) ? media.duration : null,
      liveLag: livePosition === null ? null : Math.max(0, livePosition - media.currentTime),
      quality: media.videoHeight, qualities: [...qualitySources(media).keys()].sort((first, second) => second - first)};
  }

  function findLivePosition(media) {
    if (media.duration !== Infinity || !Number.isFinite(media.currentTime) || media.currentTime < 0) return null;
    const timeline = media.seekable;
    if (!timeline.length) return null;
    const newest = timeline.length - 1;
    const start = timeline.start(newest);
    const end = timeline.end(newest);
    return Number.isFinite(start) && Number.isFinite(end) && start >= 0 && end > start
      ? Math.max(start, end - 0.5) : null;
  }

  function publicMediaUrl(value) {
    try {
      const url = new URL(value);
      return /^https?:$/.test(url.protocol) && !url.username && !url.password && url.href.length <= 4096 ? url : null;
    } catch (_) { return null; }
  }

  function qualitySources(media) {
    const choices = new Map();
    const urls = new Set();
    const current = publicMediaUrl(media.currentSrc);
    if (media.localName !== "video" || media.srcObject || !current || sample(media).encrypted) return choices;
    for (const source of Array.from(media.children).slice(0, 24)) {
      if (source.localName !== "source" || source.media || (source.type && !media.canPlayType(source.type))) continue;
      const label = /^(\d{3,4})p?$/.exec((source.dataset.quality || '').trim());
      const url = publicMediaUrl(source.src);
      if (!label || !url || url.origin !== current.origin) continue;
      const height = Number(label[1]);
      if (height >= 144 && height <= 4320 && !choices.has(height) && !urls.has(url.href) && choices.size < 8) {
        choices.set(height, url.href);
        urls.add(url.href);
      }
    }
    if (choices.size < 2 || ![...choices.values()].includes(current.href)) choices.clear();
    return choices;
  }

  function switchQuality(target, source) {
    const media = target.media;
    const time = media.currentTime;
    const resume = !media.paused && !media.ended;
    const rate = media.playbackRate;
    const operation = {target, source, outcome: "qualityPending", replacement: null, finish: null};
    const finish = (outcome, replacement = null) => {
      clearTimeout(timeout);
      media.removeEventListener("loadedmetadata", loaded);
      media.removeEventListener("error", failed);
      operation.outcome = outcome;
      operation.replacement = replacement;
    };
    const failed = event => { if (event.isTrusted) finish("qualityFailed"); };
    const loaded = event => {
      if (!event.isTrusted || operation.outcome !== "qualityPending") return;
      if (!isQualityTargetCurrent(operation) || media.currentSrc !== source || media.readyState === 0) {
        finish("qualityFailed");
        return;
      }
      try {
        media.playbackRate = rate;
        if (Number.isFinite(media.duration) && time > 0) media.currentTime = Math.min(time, media.duration);
        if (resume) media.play().catch(() => {});
        else if (!media.paused) media.pause();
      } catch (_) {}
      const replacement = rememberPlayer(media);
      players.set(replacement.id, replacement);
      finish(null, replacement);
    };
    const timeout = setTimeout(() => finish("qualityFailed"), 8_000);
    operation.finish = finish;
    qualitySwitch = operation;
    forgetPlayer(target);
    media.addEventListener("loadedmetadata", loaded);
    media.addEventListener("error", failed);
    try { media.src = source; } catch (_) { finish("qualityFailed"); }
    return {error: operation.outcome};
  }

  function isQualityTargetCurrent({target, source}) {
    const media = target.media;
    return target.url === location.href && media.isConnected && media.ownerDocument === document &&
      media.getRootNode() === target.root && !media.srcObject && media.src === source && !sample(media).encrypted;
  }

  function qualityStatus(playerId) {
    const operation = qualitySwitch;
    if (!operation || operation.target.id !== playerId) return {error: "changed"};
    if (!isQualityTargetCurrent(operation)) {
      if (operation.outcome === "qualityPending") operation.finish("changed");
      return {error: "changed"};
    }
    if (operation.outcome) return {error: operation.outcome};
    const player = operation.replacement;
    if (!matchesPlayer(player)) return {error: "changed"};
    return {player: state(player.media, player.id), previousPlayerId: playerId};
  }

  function rememberPlayer(media) {
    media.addEventListener("emptied", onPlayerEmptied);
    return {media, root: media.getRootNode(), id: `${documentKey}:${++playerCount}`, url: location.href,
      source: media.currentSrc, stream: media.srcObject};
  }

  function forgetPlayer(target) {
    target.media.removeEventListener("emptied", onPlayerEmptied);
    players.delete(target.id);
  }

  function onPlayerEmptied(event) {
    if (!event.isTrusted) return;
    for (const target of players.values()) {
      if (target.media === event.target) forgetPlayer(target);
    }
  }

  function matchesPlayer(target) {
    return players.get(target.id) === target && target.url === location.href && target.media.isConnected &&
      target.media.ownerDocument === document && target.media.getRootNode() === target.root &&
      target.media.readyState > 0 && !target.media.error &&
      target.media.currentSrc === target.source && target.media.srcObject === target.stream;
  }

  function findPlayers() {
    const candidates = [];
    for (const root of mediaRoots()) {
      for (const media of root.querySelectorAll("video, audio")) {
        if (qualitySwitch?.outcome === "qualityPending" && qualitySwitch.target.media === media) continue;
        if (media.isConnected && media.readyState > 0 && !media.error && (media.currentSrc || media.srcObject)) {
          candidates.push(media);
        }
      }
    }
    candidates.sort((first, second) => {
      return Number(!second.paused && !second.ended) - Number(!first.paused && !first.ended) ||
        (played.get(second) || 0) - (played.get(first) || 0) ||
        Number(second.localName === "video") - Number(first.localName === "video");
    });
    const previous = new Map(Array.from(players.values(), target => [target.media, target]));
    const next = new Map();
    for (const media of candidates.slice(0, 8)) {
      let target = previous.get(media);
      if (!target || !matchesPlayer(target)) {
        if (target) forgetPlayer(target);
        target = rememberPlayer(media);
      }
      next.set(target.id, target);
    }
    for (const target of players.values()) {
      if (!next.has(target.id)) forgetPlayer(target);
    }
    players = next;
    return Array.from(players.values(), target => state(target.media, target.id));
  }

  async function controlPlayer(message) {
    if (message.command === "qualityStatus") return qualityStatus(message.playerId);
    const target = players.get(message.playerId);
    if (!target || !matchesPlayer(target)) return {error: "changed"};
    const media = target.media;
    try {
      if (message.command === "status") {
        return {player: state(media, target.id)};
      } else if (message.command === "downloadSource") {
        const url = media.localName === "video" && !media.srcObject && !sample(media).encrypted && publicMediaUrl(media.currentSrc);
        if (!url) return {player: state(media, target.id), error: "downloadUnavailable"};
        url.hash = "";
        return {player: state(media, target.id), downloadUrl: url.href};
      } else if (message.command === "quality") {
        const source = qualitySources(media).get(message.value);
        if (!source || qualitySwitch?.outcome === "qualityPending") return {error: "unsupported", player: state(media, target.id)};
        if (source === media.currentSrc) return {player: state(media, target.id)};
        return switchQuality(target, source);
      } else if (message.command === "play") {
        if (media.paused || media.ended) await media.play();
      } else if (message.command === "pause") {
        if (!media.paused) media.pause();
      } else if (message.command === "mute" || message.command === "unmute") {
        media.muted = message.command === "mute";
      } else if (message.command === "goLive") {
        const livePosition = findLivePosition(media);
        if (livePosition === null) return {error: "unsupported", player: state(media, target.id)};
        if (media.currentTime < livePosition) media.currentTime = livePosition;
      } else if (message.command === "rate" && [0.75, 1, 1.25, 1.5, 2].includes(message.value)) {
        media.playbackRate = message.value;
      } else if (message.command === "seek" || message.command === "seekFraction") {
        const absolute = message.command === "seekFraction";
        const duration = media.duration;
        if (absolute ? !Number.isFinite(message.value) || message.value < 0 || message.value > 1 ||
            !Number.isFinite(duration) || duration <= 0 : ![-10, 10].includes(message.value)) {
          return {error: "unsupported", player: state(media, target.id)};
        }
        const timeline = media.seekable;
        if (!timeline.length) return {error: "unsupported", player: state(media, target.id)};
        const desired = absolute ? duration * message.value : media.currentTime + message.value;
        let nearest = timeline.start(0);
        for (let index = 0; index < timeline.length; index++) {
          const point = Math.min(timeline.end(index), Math.max(timeline.start(index), desired));
          if (Math.abs(point - desired) < Math.abs(nearest - desired)) nearest = point;
        }
        media.currentTime = nearest;
      } else {
        return {error: "unsupported", player: state(media, target.id)};
      }
      return matchesPlayer(target) ? {player: state(media, target.id)} : {error: "changed"};
    } catch (_) {
      return matchesPlayer(target) ? {error: "unsupported", player: state(media, target.id)} : {error: "changed"};
    }
  }

  function* mediaRoots() {
    const roots = [document];
    let remaining = 2500;
    yield document;
    for (const root of roots) {
      if (remaining === 0 || roots.length >= 24) break;
      const walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT);
      while (remaining > 0 && roots.length < 24) {
        const host = walker.nextNode();
        if (!host) break;
        remaining--;
        const shadow = host.shadowRoot;
        if (!shadow) continue;
        roots.push(shadow);
        if (!observedRoots.has(shadow)) {
          observedRoots.add(shadow);
          shadow.addEventListener("encrypted", report, true);
        }
        yield shadow;
      }
    }
  }

  function mediaSamples(focusUrl) {
    const playing = [];
    const ready = [];
    const other = [];
    for (const root of mediaRoots()) {
      for (const media of root.querySelectorAll("video, audio")) {
        const current = sample(media);
        if (current.encrypted) return [current];
        if (focusUrl) {
          if (!current.ready || current.audio || media.srcObject) continue;
          const actual = publicMediaUrl(current.src);
          if (!actual) continue;
          actual.hash = "";
          if (actual.href !== focusUrl) continue;
        }
        if (!current.src && !current.playing) continue;
        const bucket = current.playing ? playing : current.ready ? ready : other;
        if (bucket.length < 24) bucket.push(current);
      }
    }
    return [...playing, ...ready, ...other].slice(0, 24);
  }

  browser.runtime.onMessage.addListener(message => {
    if (message?.kind === 'sniffState') {
      sniffing = message.enabled;
      lastSample = "";
      if (topFrame) {
        if (!sniffing) shortcuts(false);
        else notifyVideo();
      }
      return undefined;
    }
    if (message?.kind === 'videoChanged' && topFrame) { notifyVideo(); return undefined; }
    if (message?.kind === "queryMediaSamples") return Promise.resolve({url: location.href, samples: mediaSamples(message.focusUrl)});
    if (message?.kind === "queryPlayers") return Promise.resolve(findPlayers());
    if (message?.kind === "controlPlayer") return controlPlayer(message);
    return undefined;
  });
  addEventListener("pagehide", () => {
    if (qualitySwitch?.outcome === "qualityPending") qualitySwitch.finish("changed");
    qualitySwitch = undefined;
    for (const target of players.values()) forgetPlayer(target);
  });
  for (const event of ["loadedmetadata", "playing", "encrypted"]) addEventListener(event, report, true);
  if (!topFrame) return;

  // Restrict the page gesture to actual empty space, including padding around text.
  function isBlank(x, y) {
    const node = document.elementFromPoint(x, y);
    if (!node || node.isContentEditable || node.closest('a,button,input,textarea,select,label,video,audio,img,canvas,svg,iframe,[role=button],[onclick],[contenteditable]') ||
        getComputedStyle(node).cursor === 'pointer' || !getSelection()?.isCollapsed) return false;
    // Firefox may resolve a caret to the parent for user-select:all.
    const bounds = document.createRange();
    for (const child of node.childNodes) {
      if (child.nodeType !== Node.TEXT_NODE || !child.textContent.trim()) continue;
      bounds.selectNodeContents(child);
      for (const box of bounds.getClientRects()) {
        if (x >= box.left - 5 && x <= box.right + 5 && y >= box.top - 6 && y <= box.bottom + 6) return false;
      }
    }
    const caret = document.caretPositionFromPoint?.(x, y);
    const text = caret?.offsetNode;
    if (text?.nodeType === Node.TEXT_NODE) {
      const range = document.createRange();
      range.setStart(text, Math.max(0, caret.offset - 1));
      range.setEnd(text, Math.min(text.length, caret.offset + 1));
      for (const box of range.getClientRects())
        if (x >= box.left && x <= box.right && y >= box.top && y <= box.bottom) return false;
    }
    return true;
  }
  let hold;
  function cancelHold() { clearTimeout(hold); }
  addEventListener('touchstart', e => {
    cancelHold();
    if (!e.isTrusted || e.touches.length !== 1) return;
    const {clientX:x, clientY:y} = e.touches[0];
    if (!isBlank(x,y)) return;
    hold = setTimeout(() => {
      if (!document.hidden && isBlank(x,y)) {
        try { port?.postMessage({event:'toolbox', url:location.href}); } catch (_) {}
      }
    }, 550);
  }, {capture:true, passive:true});
  for (const type of ['touchmove','touchend','touchcancel','scroll','pagehide'])
    addEventListener(type, cancelHold, {capture:true, passive:true});
  let notice;
  function notifyVideo() {
    if (notice || document.hidden || !port) return;
    notice = setTimeout(() => {
      notice = undefined;
      if (!port || document.hidden) return;
      try { port.postMessage({event:'changed', url:location.href}); } catch (_) {}
    }, 220);
  }
  const shortcuts = jianVideoShortcuts(media => !media.srcObject && !sample(media).encrypted &&
    Boolean(media.currentSrc || media.src), (media, action) => {
      if (!port || document.hidden) return;
      if (action === 'choose') {
        try { port.postMessage({event:'choose', url:location.href}); } catch (_) {}
        return;
      }
      findPlayers();
      const target = [...players.values()].find(player => player.media === media);
      const url = publicMediaUrl(media.currentSrc || media.src);
      if (url) url.hash = '';
      try {
        port.postMessage({event:action, url:location.href, playerId:target?.id || '', source:url?.href || ''});
      } catch (_) {}
    });

  function retryConnection() {
    if (!active || document.hidden || retryTimer !== undefined || retries >= 8) return;
    const delay = Math.min(3200, 150 * (2 ** retries++));
    retryTimer = setTimeout(() => {
      retryTimer = undefined;
      connect();
    }, delay);
  }

  function connect() {
    if (!active || document.hidden || port) return;
    let target;
    try {
      target = browser.runtime.connectNative("jianMediaSniffer");
    } catch (_) {
      retryConnection();
      return;
    }
    port = target;
    notifyVideo();
    target.onDisconnect.addListener(() => {
      if (port !== target) return;
      port = null;
      shortcuts(false);
      retryConnection();
    });
    target.onMessage.addListener(async message => {
      if (!["snapshot", "queryPlayback", "controlPlayback"].includes(message?.action) ||
          typeof message.id !== "string" || message.url !== location.href) return;
      retries = 0;
      const url = location.href;
      const samples = message.action === "snapshot" ? mediaSamples(message.focusUrl) : [];
      try {
        const result = await browser.runtime.sendMessage({kind: message.action, page: url, samples, focusUrl: message.focusUrl,
          frameId: message.frameId, playerId: message.playerId, command: message.command, value: message.value});
        if (port === target && url === location.href) {
          target.postMessage({id: message.id, url, result: result || null});
          if (typeof message.shortcuts === 'boolean') shortcuts(message.shortcuts && !!result && !result.protected);
        }
      } catch (_) {}
    });
  }

  addEventListener("pagehide", () => {
    active = false;
    shortcuts(false);
    clearTimeout(retryTimer);
    retryTimer = undefined;
    const previous = port;
    port = null;
    previous?.disconnect();
  });
  function resume() {
    retries = 0;
    connect();
    notifyVideo();
  }
  addEventListener("pageshow", () => { active = true; resume(); });
  document.addEventListener("visibilitychange", () => { if (!document.hidden) resume(); });
  connect();
})();
