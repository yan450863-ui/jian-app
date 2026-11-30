(() => {
  "use strict";
  const topFrame = window === window.top;
  let port;
  let lastSample = "";
  let lastSent = 0;

  function sample(media, encrypted = false) {
    return {src: (media.currentSrc || media.src || "").slice(0, 4097),
      audio: media.localName === "audio", playing: !media.paused && !media.ended,
      duration: Number.isFinite(media.duration) && media.duration > 0 ? Math.min(media.duration, 86400) : 0,
      encrypted: encrypted || Boolean(media.mediaKeys)};
  }

  function report(event) {
    if (!event.isTrusted || !(event.target instanceof HTMLMediaElement)) return;
    const current = sample(event.target, event.type === "encrypted");
    const key = JSON.stringify(current);
    const now = Date.now();
    if (!current.encrypted && (key === lastSample || now - lastSent < 120)) return;
    lastSample = key;
    lastSent = now;
    browser.runtime.sendMessage({kind: "player", page: location.href, sample: current}).catch(() => {});
  }

  for (const event of ["loadedmetadata", "playing", "encrypted"]) addEventListener(event, report, true);
  if (!topFrame) return;

  function connect() {
    if (port) return;
    const target = browser.runtime.connectNative("jianMediaSniffer");
    port = target;
    target.onDisconnect.addListener(() => { if (port === target) port = null; });
    target.onMessage.addListener(async message => {
      if (message?.action !== "snapshot" || typeof message.id !== "string" || message.url !== location.href) return;
      const url = location.href;
      const samples = [];
      for (const media of document.querySelectorAll("video, audio")) {
        if (samples.length >= 24) break;
        samples.push(sample(media));
      }
      try {
        const result = await browser.runtime.sendMessage({kind: "snapshot", page: url, samples});
        if (port === target && url === location.href) target.postMessage({id: message.id, url, result: result || null});
      } catch (_) {}
    });
  }

  addEventListener("pagehide", () => { if (port) { port.disconnect(); port = null; } });
  addEventListener("pageshow", connect);
  connect();
})();
