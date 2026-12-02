(() => {
  "use strict";
  const topFrame = window === window.top;
  let port;
  let active = true;
  let retryTimer;
  let retries = 0;
  let lastSample = "";
  let lastSent = 0;
  const played = new WeakMap();
  const documentKey = Array.from(crypto.getRandomValues(new Uint32Array(4))).join("-");
  let playerCount = 0;
  let selectedPlayer;

  function sample(media, encrypted = false) {
    return {src: (media.currentSrc || media.src || "").slice(0, 4097),
      audio: media.localName === "audio", playing: !media.paused && !media.ended,
      ready: media.readyState > 0 && !media.error && Boolean(media.currentSrc),
      duration: Number.isFinite(media.duration) && media.duration > 0 ? Math.min(media.duration, 86400) : 0,
      encrypted: encrypted || Boolean(media.mediaKeys)};
  }

  function report(event) {
    if (!event.isTrusted || !(event.target instanceof HTMLMediaElement)) return;
    if (event.type === "playing") played.set(event.target, Date.now());
    const current = sample(event.target, event.type === "encrypted");
    const key = JSON.stringify(current);
    const now = Date.now();
    if (!current.encrypted && (key === lastSample || now - lastSent < 120)) return;
    lastSample = key;
    lastSent = now;
    browser.runtime.sendMessage({kind: "player", page: location.href, sample: current}).catch(() => {});
  }

  function state(media, id) {
    return {id, playing: !media.paused && !media.ended, video: media.localName === "video",
      playedAt: played.get(media) || 0, rate: media.playbackRate, seekable: media.seekable.length > 0,
      position: media.currentTime, duration: Number.isFinite(media.duration) ? media.duration : null};
  }

  function findPlayer() {
    const candidates = Array.from(document.querySelectorAll("video, audio"))
      .filter(media => media.readyState > 0 && !media.error && (media.currentSrc || media.srcObject));
    candidates.sort((first, second) => {
      const left = state(first, "");
      const right = state(second, "");
      return Number(right.playing) - Number(left.playing) || right.playedAt - left.playedAt ||
        Number(right.video) - Number(left.video);
    });
    const media = candidates[0];
    if (!media) return null;
    selectedPlayer = {media, id: `${documentKey}:${++playerCount}`, url: location.href,
      source: media.currentSrc, stream: media.srcObject};
    return state(media, selectedPlayer.id);
  }

  async function controlPlayer(message) {
    const target = selectedPlayer;
    if (!target || target.id !== message.playerId || target.url !== location.href ||
        !target.media.isConnected || target.media.currentSrc !== target.source ||
        target.media.srcObject !== target.stream) return {error: "changed"};
    const media = target.media;
    try {
      if (message.command === "play") {
        if (media.paused || media.ended) await media.play();
      } else if (message.command === "pause") {
        if (!media.paused) media.pause();
      } else if (message.command === "rate" && [0.75, 1, 1.25, 1.5, 2].includes(message.value)) {
        media.playbackRate = message.value;
      } else if (message.command === "seek" && [-10, 10].includes(message.value)) {
        const timeline = media.seekable;
        if (!timeline.length) return {error: "unsupported", player: state(media, target.id)};
        const desired = media.currentTime + message.value;
        let nearest = timeline.start(0);
        for (let index = 0; index < timeline.length; index++) {
          const point = Math.min(timeline.end(index), Math.max(timeline.start(index), desired));
          if (Math.abs(point - desired) < Math.abs(nearest - desired)) nearest = point;
        }
        media.currentTime = nearest;
      } else {
        return {error: "unsupported", player: state(media, target.id)};
      }
      return {player: state(media, target.id)};
    } catch (_) {
      return {error: "unsupported", player: state(media, target.id)};
    }
  }

  function mediaSamples() {
    const samples = [];
    for (const media of document.querySelectorAll("video, audio")) {
      if (samples.length >= 24) break;
      samples.push(sample(media));
    }
    return samples;
  }

  browser.runtime.onMessage.addListener(message => {
    if (message?.kind === "queryMediaSamples") return Promise.resolve({url: location.href, samples: mediaSamples()});
    if (message?.kind === "queryPlayer") return Promise.resolve(findPlayer());
    if (message?.kind === "controlPlayer") return controlPlayer(message);
    return undefined;
  });
  addEventListener("pagehide", () => { selectedPlayer = undefined; });
  for (const event of ["loadedmetadata", "playing", "encrypted"]) addEventListener(event, report, true);
  if (!topFrame) return;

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
    target.onDisconnect.addListener(() => {
      if (port !== target) return;
      port = null;
      retryConnection();
    });
    target.onMessage.addListener(async message => {
      if (!["snapshot", "queryPlayback", "controlPlayback"].includes(message?.action) ||
          typeof message.id !== "string" || message.url !== location.href) return;
      retries = 0;
      const url = location.href;
      const samples = message.action === "snapshot" ? mediaSamples() : [];
      try {
        const result = await browser.runtime.sendMessage({kind: message.action, page: url, samples,
          frameId: message.frameId, playerId: message.playerId, command: message.command, value: message.value});
        if (port === target && url === location.href) target.postMessage({id: message.id, url, result: result || null});
      } catch (_) {}
    });
  }

  addEventListener("pagehide", () => {
    active = false;
    clearTimeout(retryTimer);
    retryTimer = undefined;
    const previous = port;
    port = null;
    previous?.disconnect();
  });
  function resume() {
    retries = 0;
    connect();
  }
  addEventListener("pageshow", () => { active = true; resume(); });
  document.addEventListener("visibilitychange", () => { if (!document.hidden) resume(); });
  connect();
})();
