(() => {
  "use strict";
  const pages = new Map();
  const filter = {urls: ["http://*/*", "https://*/*"], types: ["media", "xmlhttprequest", "other"]};
  const baseRank = {HLS: 80, DASH: 80, Video: 52, Audio: 34, Segment: 0};

  function httpUrl(value) {
    if (typeof value !== "string" || value.length > 4096) return null;
    try {
      const url = new URL(value);
      if (!["http:", "https:"].includes(url.protocol) || !url.href.startsWith(url.origin + "/")) return null;
      return url;
    } catch (_) { return null; }
  }

  function pageKey(value) {
    const url = httpUrl(value);
    if (!url) return "";
    if (!/^#!?\//.test(url.hash)) url.hash = "";
    return url.href;
  }

  function boundedSet(map, key, value, limit) {
    map.delete(key);
    map.set(key, value);
    if (map.size > limit) map.delete(map.keys().next().value);
  }

  function reset(tabId, value) {
    const url = pageKey(value);
    pages.delete(tabId);
    if (!url || tabId < 0) return null;
    const page = {url, pending: new Map(), media: new Map(), pieces: new Map(), blob: false, protected: false};
    boundedSet(pages, tabId, page, 32);
    return page;
  }

  function classify(path, mime) {
    if (/^(?:application|audio)\/(?:vnd\.apple\.mpegurl|x-mpegurl|mpegurl)$/.test(mime)) return "HLS";
    if (mime === "application/dash+xml") return "DASH";
    if (/\.(ts|m4s|cmfv|cmfa|m4f|isma|ismv)$/.test(path) || /^(video|audio)\/(mp2t|iso\.segment)$/.test(mime)) return "Segment";
    if (mime.startsWith("video/")) return "Video";
    if (mime.startsWith("audio/")) return "Audio";
    if (/\.(m3u8|m3u)$/.test(path)) return "HLS";
    if (path.endsWith(".mpd")) return "DASH";
    if (/\.(mp4|m4v|webm|mov|ogv|flv|mkv|3gp)$/.test(path)) return "Video";
    if (/\.(mp3|m4a|aac|ogg|oga|opus|wav|flac)$/.test(path)) return "Audio";
    return "";
  }

  function add(page, value, mime, fromNetwork, player = null) {
    if (page.protected) return;
    const url = httpUrl(value);
    if (!url) return;
    url.hash = "";
    const path = url.pathname.toLowerCase();
    let kind = classify(path, mime);
    if (!kind && player && (player.playing || player.duration > 0)) kind = player.audio ? "Audio" : "Video";
    if (!kind) return;
    const key = url.href;
    const previous = page.media.get(key) || page.pieces.get(key);
    const definitive = /mpegurl|dash\+xml|mp2t|iso\.segment/.test(mime);
    if (previous && (previous.definitive || (!definitive && (previous.fromNetwork || !fromNetwork)))) {
      kind = previous.kind;
    }
    const playing = Boolean(player?.playing || previous?.playing);
    const duration = Math.max(player?.duration || 0, previous?.duration || 0);
    const advert = /[.\-/_](ads?|advert(?:ising)?|preroll|midroll|promo|doubleclick|googleads)([.\-/_]|$)/i.test(url.hostname + path);
    const observed = fromNetwork || previous?.fromNetwork || false;
    const score = baseRank[kind] + (observed ? 10 : 0) + (playing ? 40 : 0) + (duration >= 60 ? 12 : 0) - (advert ? 55 : 0);
    const item = {url: key, kind, definitive: definitive || previous?.definitive || false,
      fromNetwork: observed, playing, duration, score};
    if (kind === "Segment") {
      page.media.delete(key);
      boundedSet(page.pieces, key, item, 40);
    } else {
      page.pieces.delete(key);
      boundedSet(page.media, key, item, 48);
    }
  }

  browser.webNavigation.onBeforeNavigate.addListener(event => {
    if (event.frameId === 0) pages.delete(event.tabId);
  });
  browser.webNavigation.onCommitted.addListener(event => {
    if (event.frameId === 0 && pages.get(event.tabId)?.url !== pageKey(event.url)) reset(event.tabId, event.url);
  });
  function moved(event) {
    if (event.frameId === 0 && pages.get(event.tabId)?.url !== pageKey(event.url)) reset(event.tabId, event.url);
  }
  browser.webNavigation.onHistoryStateUpdated.addListener(moved);
  browser.webNavigation.onReferenceFragmentUpdated.addListener(moved);
  browser.tabs.onRemoved.addListener(tabId => pages.delete(tabId));

  browser.webRequest.onBeforeRequest.addListener(event => {
    if (event.tabId < 0 || event.incognito || event.method !== "GET") return;
    const document = pageKey(event.documentUrl);
    const page = pages.get(event.tabId) || (event.frameId === 0 && document && reset(event.tabId, document));
    if (!page || (event.frameId === 0 && document && document !== page.url)) return;
    boundedSet(page.pending, event.requestId, true, 256);
  }, filter);

  browser.webRequest.onResponseStarted.addListener(event => {
    if (event.tabId < 0 || event.incognito) return;
    const page = pages.get(event.tabId);
    if (!page?.pending.delete(event.requestId) || event.statusCode < 200 || event.statusCode >= 300) return;
    const mime = (event.responseHeaders?.find(header => header.name.toLowerCase() === "content-type")?.value || "")
      .toLowerCase().split(";", 1)[0].trim();
    if (/^(image\/|text\/html|application\/(json|javascript))/.test(mime)) return;
    add(page, event.url, mime, true);
  }, filter, ["responseHeaders"]);
  browser.webRequest.onErrorOccurred.addListener(event => pages.get(event.tabId)?.pending.delete(event.requestId), filter);

  function note(page, sample) {
    if (!sample || typeof sample.src !== "string") return;
    if (sample.encrypted) {
      page.protected = true;
      page.media.clear();
      page.pieces.clear();
    } else if (sample.src.startsWith("blob:")) {
      page.blob = true;
    } else {
      add(page, sample.src, "", false, sample);
    }
  }

  browser.runtime.onMessage.addListener((message, sender) => {
    if (!message || !sender.tab || sender.tab.incognito || !httpUrl(sender.url)) return undefined;
    const top = sender.frameId === 0;
    const url = pageKey(message.page);
    let page = pages.get(sender.tab.id);
    if (top && url && !page) page = reset(sender.tab.id, message.page);
    if (!page || (top && page.url !== url)) return undefined;
    if (message.kind === "player") note(page, message.sample);
    if (message.kind !== "snapshot" || !top) return undefined;
    for (const sample of message.samples.slice(0, 24)) note(page, sample);
    const media = [...page.media.values()].sort((first, second) => second.score - first.score);
    const pieces = [...page.pieces.values()].reverse().slice(0, 8);
    return Promise.resolve({media: media.slice(0, 20), pieces, blob: page.blob, protected: page.protected});
  });
})();
