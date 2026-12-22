(() => {
  "use strict";
  const pages = new Map();
  let enabled = false;
  function activate(value) {
    enabled = value;
    if (!enabled) pages.clear();
    browser.tabs.query({}).then(tabs => {
      for (const tab of tabs) if (!tab.incognito)
        browser.tabs.sendMessage(tab.id, {kind:"sniffState", enabled}).catch(() => {});
    }).catch(() => {});
  }
  function connectControl() {
    try {
      const port = browser.runtime.connectNative("jianSnifferControl");
      port.onMessage.addListener(message => activate(message.enabled === true));
      port.onDisconnect.addListener(() => { activate(false); setTimeout(connectControl, 1500); });
    } catch (_) { setTimeout(connectControl, 1500); }
  }
  connectControl();
  const filter = {urls: ["http://*/*", "https://*/*"], types: ["media", "xmlhttprequest", "other"]};
  const baseRank = {HLS: 80, DASH: 80, Video: 52, Audio: 34, Segment: 0};
  const genericTypes = new Set(["", "application/octet-stream", "binary/octet-stream", "application/download", "application/force-download"]);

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
    if (!enabled) return null;
    const url = pageKey(value);
    pages.delete(tabId);
    if (!url || tabId < 0) return null;
    const page = {url, pending: new Map(), media: new Map(), pieces: new Map(), responseHints: new Map(),
      rejected: new Map(), blob: false, protected: false};
    boundedSet(pages, tabId, page, 32);
    return page;
  }

  function extensionKind(path) {
    if (/\.(ts|m4s|cmfv|cmfa|m4f|isma|ismv)$/.test(path)) return "Segment";
    if (/\.(m3u8|m3u)$/.test(path)) return "HLS";
    if (path.endsWith(".mpd")) return "DASH";
    if (/\.(mp4|m4v|webm|mov|ogv|flv|mkv|3gp)$/.test(path)) return "Video";
    if (/\.(mp3|m4a|aac|ogg|oga|opus|wav|flac)$/.test(path)) return "Audio";
    return "";
  }

  function filenameOf(disposition) {
    const extended = /(?:^|;)\s*filename\*\s*=\s*utf-8'[^']*'([^;]+)/i.exec(disposition)?.[1];
    if (extended) {
      try { return decodeURIComponent(extended.trim()); } catch (_) {}
    }
    const plain = /(?:^|;)\s*filename\s*=\s*(?:"([^"\r\n]*)"|([^;\r\n]*))/i.exec(disposition);
    return (plain?.[1] ?? plain?.[2] ?? "").trim();
  }

  function isHlsMime(mime) {
    return typeof mime === "string" && /^(?:application|audio|video)\/(?:vnd\.apple\.mpegurl|x-mpegurl|mpegurl)$/.test(mime);
  }

  function classify(path, mime, name) {
    if (isHlsMime(mime)) return "HLS";
    if (mime === "application/dash+xml") return "DASH";
    if (/^(?:video|audio|application)\/(?:mp2t|iso\.segment)$/.test(mime)) return "Segment";
    const byName = extensionKind(name.toLowerCase());
    const byPath = extensionKind(path);
    if (/^(?:video|audio)\//.test(mime)) {
      if (byName === "Segment" || byPath === "Segment") return "Segment";
      return mime.startsWith("video/") ? "Video" : "Audio";
    }
    const hint = byName || byPath;
    if (genericTypes.has(mime) || (hint === "HLS" && mime === "text/plain") ||
        (hint === "DASH" && ["text/plain", "application/xml", "text/xml"].includes(mime))) return hint;
    return "";
  }

  function isManifest(kind) { return kind === "HLS" || kind === "DASH"; }

  function putCandidate(page, item) {
    const key = item.url;
    if (item.kind === "Segment") {
      page.media.delete(key);
      boundedSet(page.pieces, key, item, 40);
    } else {
      page.pieces.delete(key);
      page.media.set(key, item);
      if (page.media.size > 48) {
        let weakest = item;
        for (const candidate of page.media.values()) {
          if (candidate.score <= weakest.score) weakest = candidate;
        }
        page.media.delete(weakest.url);
      }
    }
  }

  function add(page, value, response = null, player = null, {fromSnapshot = false, keepPaused = false} = {}) {
    if (page.protected) return;
    const url = httpUrl(value);
    if (!url) return;
    url.hash = "";
    const key = url.href;
    const path = url.pathname.toLowerCase();
    const mime = response?.mime || "";
    const name = response?.name || "";
    const previous = page.media.get(key) || page.pieces.get(key);
    const inPlayer = Boolean(player && (player.playing || player.duration > 0 || player.ready));
    const declaredHls = player?.ready === true && isHlsMime(player.mime);
    const hint = page.responseHints.get(key);
    const rejected = page.rejected.get(key);
    const plainHls = fromSnapshot && rejected === "text/plain" && declaredHls && !extensionKind(path);
    let kind = classify(path, mime, name);
    let authority = response ? (genericTypes.has(mime) || mime.startsWith("text/") ? 2 : 3) : 1;
    if (response) {
      if (!kind) {
        if (genericTypes.has(mime)) return;
        boundedSet(page.rejected, key, mime === "text/plain" && !extensionKind(name) ? "text/plain" : true, 128);
        page.responseHints.delete(key);
        page.media.delete(key);
        page.pieces.delete(key);
        return;
      }
      if (hint?.kind && hint.authority > authority) {
        kind = hint.kind;
        authority = hint.authority;
      }
      boundedSet(page.responseHints, key, {kind, authority, fileName: response.name,
        contentType: mime, referrerUrl: response.referrerUrl}, 128);
      page.rejected.delete(key);
    } else {
      if (rejected && !plainHls) return;
      if (hint?.kind) {
        kind = hint.kind;
        authority = hint.authority;
      }
    }
    if (!kind && inPlayer) {
      kind = declaredHls ? "HLS" : player.audio ? "Audio" : "Video";
    }
    if (!kind) return;
    if (previous && previous.authority > authority) kind = previous.originalKind;
    const originalKind = kind;
    const playerConfirmed = inPlayer || previous?.playerConfirmed || false;
    const duration = Math.max(player?.duration || 0, previous?.duration || 0);
    const fragmentHint = previous?.fragmentHint || (response && response.type !== "media" &&
      /(?:^|[\-_.\/])(?:init(?:ialization)?|(?:segment|chunk|frag(?:ment)?|part)[-_.]?\d+)[^/]*\.(?:mp4|m4a|m4v)$/.test(name.toLowerCase() || path));
    const advert = /(?:^|[.\-/_])(?:ads?|advert(?:ising)?|preroll|midroll|promo|doubleclick|googleads)([.\-/_]|$)/i.test(url.hostname + path);
    if (!playerConfirmed && fragmentHint && (kind === "Video" || kind === "Audio") &&
        [...page.media.values()].some(item => item.directory && key.startsWith(item.directory))) kind = "Segment";
    const maxAuthority = Math.max(authority, previous?.authority || 0);
    const score = baseRank[originalKind] + (maxAuthority > 1 ? 10 : 0) + (playerConfirmed ? 22 : 0) +
      (duration >= 60 ? 12 : 0) - (advert ? 55 : 0);
    const directory = isManifest(kind) ? new URL(".", url).href : "";
    const candidate = {url: key, kind, directory, originalKind, authority: maxAuthority, fragmentHint, playerConfirmed, duration, advert, score,
      height: player?.height || previous?.height || 0,
      bytes: response?.bytes || previous?.bytes || 0,
      fileName: response?.name || previous?.fileName || hint?.fileName || "",
      contentType: mime || previous?.contentType || hint?.contentType || "",
      referrerUrl: response ? response.referrerUrl : previous?.referrerUrl || hint?.referrerUrl || ""};
    if (plainHls) return candidate;
    putCandidate(page, candidate);
    if (directory) {
      for (const item of page.media.values()) {
        if (!item.playerConfirmed && item.fragmentHint && !isManifest(item.kind) && item.url.startsWith(directory)) {
          putCandidate(page, {...item, kind: "Segment"});
        }
      }
    }
    return inPlayer && (player.playing || keepPaused) ? candidate : undefined;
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
    if (!enabled || event.tabId < 0 || event.incognito || event.method !== "GET") return;
    const document = pageKey(event.documentUrl);
    const page = pages.get(event.tabId) || (event.frameId === 0 && document && reset(event.tabId, document));
    if (!page || (event.frameId === 0 && document && document !== page.url)) return;
    boundedSet(page.pending, event.requestId, {referrerUrl: ""}, 256);
  }, filter);

  browser.webRequest.onBeforeSendHeaders.addListener(event => {
    if (!enabled || event.tabId < 0 || event.incognito) return;
    const pending = pages.get(event.tabId)?.pending.get(event.requestId);
    if (!pending) return;
    const raw = event.requestHeaders?.find(entry => entry.name.toLowerCase() === "referer")?.value || "";
    pending.referrerUrl = httpUrl(raw)?.href || "";
  }, filter, ["requestHeaders"]);

  browser.webRequest.onResponseStarted.addListener(event => {
    if (!enabled || event.tabId < 0 || event.incognito) return;
    const page = pages.get(event.tabId);
    const pending = page?.pending.get(event.requestId);
    if (!pending || !page.pending.delete(event.requestId) || event.statusCode < 200 || event.statusCode >= 300 ||
        [204, 205].includes(event.statusCode)) return;
    const header = name => event.responseHeaders?.find(entry => entry.name.toLowerCase() === name)?.value || "";
    const mime = header("content-type").toLowerCase().split(";", 1)[0].trim();
    const count = page.media.size;
    add(page, event.url, {mime, name: filenameOf(header("content-disposition").slice(0, 4096)),
      bytes: Number(header("content-range").match(/\/(\d+)$/)?.[1] || (event.statusCode === 200 ? header("content-length") : 0)),
      referrerUrl: pending.referrerUrl, type: event.type});
    if (count !== page.media.size) notifyTop(event.tabId);
  }, filter, ["responseHeaders"]);
  browser.webRequest.onErrorOccurred.addListener(event => pages.get(event.tabId)?.pending.delete(event.requestId), filter);

  function note(page, sample, options) {
    if (!sample || typeof sample.src !== "string") return;
    if (sample.encrypted) {
      page.protected = true;
      page.media.clear();
      page.pieces.clear();
      page.responseHints.clear();
      page.rejected.clear();
    } else if (sample.src.startsWith("blob:")) {
      page.blob = true;
    } else {
      return add(page, sample.src, null, sample, options);
    }
  }

  async function childFrames(tabId) {
    try {
      const frames = await browser.webNavigation.getAllFrames({tabId}) || [];
      return frames.filter(frame => frame.frameId !== 0 && httpUrl(frame.url)).slice(0, 23);
    } catch (_) { return []; }
  }

  async function queryPlayback(tabId, page) {
    const frameIds = [0, ...(await childFrames(tabId)).map(frame => frame.frameId)];
    const players = await Promise.all(frameIds.map(async frameId => {
      if (pages.get(tabId) !== page) return [];
      try {
        const reply = await browser.tabs.sendMessage(tabId, {kind: "queryPlayers"}, {frameId});
        return Array.isArray(reply) ? reply.slice(0, 8).filter(player => player?.id)
          .map(player => ({...player, frameId: String(frameId)})) : [];
      } catch (_) { return []; }
    }));
    if (pages.get(tabId) !== page) return {error: "changed"};
    const candidates = players.flat().sort((first, second) =>
      Number(second.playing) - Number(first.playing) || second.playedAt - first.playedAt ||
      Number(second.video) - Number(first.video));
    return candidates.length ? {players: candidates.slice(0, 8)} : {error: "empty"};
  }

  async function snapshot(tabId, page, samples, focusUrl) {
    const playing = new Set();
    const sampled = [];
    let hasPlayback = false;
    function record(items) {
      if (!Array.isArray(items)) return;
      for (const sample of items.slice(0, 24)) {
        if (sample?.playing === true) hasPlayback = true;
        if (sample?.encrypted) note(page, sample);
        else sampled.push(sample);
      }
    }
    record(samples);
    if (!page.protected) {
      let open = true;
      let timer;
      const collect = async () => {
        const frames = await childFrames(tabId);
        if (!open || pages.get(tabId) !== page) return;
        await Promise.all(frames.map(async ({frameId, url}) => {
          try {
            const reply = await browser.tabs.sendMessage(tabId, {kind: "queryMediaSamples", focusUrl}, {frameId});
            if (open && pages.get(tabId) === page && pageKey(reply?.url) === pageKey(url)) record(reply.samples);
          } catch (_) {}
        }));
      };
      await Promise.race([collect(), new Promise(resolve => { timer = setTimeout(resolve, 600); })]);
      open = false;
      clearTimeout(timer);
    }
    if (pages.get(tabId) !== page) return null;
    const playerMedia = new Map();
    if (!page.protected) {
      for (const sample of sampled) {
        if (focusUrl) {
          if (sample?.ready !== true || sample.audio) continue;
          const url = httpUrl(sample.src);
          if (!url) continue;
          url.hash = "";
          if (url.href !== focusUrl) continue;
        }
        const item = note(page, sample, {fromSnapshot: true, keepPaused: Boolean(focusUrl)});
        if (!item) continue;
        playerMedia.set(item.url, item);
        if (sample.playing) playing.add(item.url);
      }
    }
    const serialize = ({url, kind, fileName, contentType, referrerUrl, height, duration, bytes}) => ({url, kind, playing: playing.has(url),
      ...(height ? {height} : {}), ...(duration ? {duration} : {}), ...(bytes ? {bytes} : {}),
      ...(fileName ? {fileName} : {}), ...(contentType ? {contentType} : {}), ...(referrerUrl ? {referrerUrl} : {})});
    if (focusUrl) {
      const match = playerMedia.get(focusUrl);
      return {media: match && ["Video", "HLS"].includes(match.kind) ? [serialize(match)] : [], pieces: [],
        blob: page.blob, protected: page.protected, hasPlayback};
    }
    const candidates = new Map(page.media);
    for (const [url, item] of playerMedia) {
      if (!item.advert && item.kind !== "Segment" && !candidates.has(url) && !page.pieces.has(url)) candidates.set(url, item);
    }
    const activeMedia = item => Number(!item.advert && playing.has(item.url));
    const recentScore = item => item.score + (playing.has(item.url) ? 40 : 0);
    const media = [...candidates.values()].sort((first, second) =>
      activeMedia(second) - activeMedia(first) || recentScore(second) - recentScore(first));
    const pieces = [...page.pieces.values()].reverse().slice(0, 8);
    return {media: media.slice(0, 20).map(serialize), pieces: pieces.map(serialize), blob: page.blob,
      protected: page.protected, hasPlayback};
  }

  async function controlPlayback(tabId, page, message) {
    const {playerId, command, value} = message;
    const frameId = Number(message.frameId);
    if (!Number.isSafeInteger(frameId) || frameId < 0 || String(frameId) !== message.frameId ||
        typeof playerId !== "string" ||
        pages.get(tabId) !== page) return {error: "changed"};
    try {
      const result = await browser.tabs.sendMessage(tabId, {kind: "controlPlayer", playerId, command, value}, {frameId});
      if (pages.get(tabId) !== page || !result) return {error: "changed"};
      if (command === "downloadSource" && page.protected) return {error: "downloadUnavailable",
        player: result.player ? {...result.player, frameId: message.frameId} : null};
      return result.player ? {...result, player: {...result.player, frameId: message.frameId}} : result;
    } catch (_) { return {error: "changed"}; }
  }

  function notifyTop(tabId) {
    browser.tabs.sendMessage(tabId, {kind:'videoChanged'}, {frameId:0}).catch(() => {});
  }

  browser.runtime.onMessage.addListener((message, sender) => {
    if (!message || !sender.tab || sender.tab.incognito || !httpUrl(sender.url)) return undefined;
    if (message.kind === "sniffState") return Promise.resolve(enabled);
    if (!enabled) return undefined;
    const top = sender.frameId === 0;
    const url = pageKey(message.page);
    let page = pages.get(sender.tab.id);
    if (top && url && !page) page = reset(sender.tab.id, message.page);
    if (!page || (top && page.url !== url)) return undefined;
    if (message.kind === "player") {
      note(page, message.sample);
      notifyTop(sender.tab.id);
    }
    if (top && message.kind === "queryPlayback") return queryPlayback(sender.tab.id, page);
    if (top && message.kind === "controlPlayback") return controlPlayback(sender.tab.id, page, message);
    if (message.kind !== "snapshot" || !top) return undefined;
    if (message.focusUrl == null) return snapshot(sender.tab.id, page, message.samples);
    const focus = httpUrl(message.focusUrl);
    if (!focus) return null;
    focus.hash = "";
    return snapshot(sender.tab.id, page, message.samples, focus.href);
  });
})();
