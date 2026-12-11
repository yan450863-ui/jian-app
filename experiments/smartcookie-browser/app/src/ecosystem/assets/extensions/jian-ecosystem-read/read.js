(() => {
  "use strict";
  if (window.top !== window || browser.extension.inIncognitoContext) return;

  const excluded = "form,input,textarea,select,button,option,script,style,template,noscript,iframe,object,embed,svg,canvas,dialog,[contenteditable],[hidden],[inert],[aria-hidden='true']";
  const limit = 65536;
  let active = null;
  let retryCount = 0;
  let retryTimer = null;
  let latest = null;
  const actionExcluded = "form,[contenteditable],[hidden],[inert],[aria-hidden='true'],dialog";
  const labelExcluded = "input,textarea,select,iframe,[contenteditable],[hidden],[inert],[aria-hidden='true']";

  function bodyText() {
    const body = document.body;
    if (!body || document.contentType !== "text/html" || document.designMode === "on") return "";
    const main = document.querySelector("main,article,[role='main']");
    const filter = {
      acceptNode(element) {
        if (element.matches(excluded)) return NodeFilter.FILTER_REJECT;
        const style = window.getComputedStyle(element);
        return style.display === "none" || style.visibility !== "visible" || style.opacity === "0" ||
            style.contentVisibility === "hidden" ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT;
      }
    };
    if (filter.acceptNode(body) !== NodeFilter.FILTER_ACCEPT) return "";
    const walker = document.createTreeWalker(body, NodeFilter.SHOW_ELEMENT, filter);
    const chunks = [];
    let length = 0;
    let remaining = 12000;
    for (let element = body; element && remaining > 0 && length < limit; element = walker.nextNode()) {
      remaining--;
      if (main && !main.contains(element)) continue;
      for (const child of element.childNodes) {
        if (--remaining < 0 || length >= limit) break;
        if (child.nodeType !== Node.TEXT_NODE) continue;
        const text = child.data.slice(0, limit - length).replace(/\s+/g, " ").trim();
        if (text) {
          chunks.push(text);
          length += text.length + 1;
        }
      }
    }
    return chunks.join("\n").slice(0, limit);
  }

  function viewportAvailable() {
    return Number.isFinite(window.innerWidth) && Number.isFinite(window.innerHeight) &&
      window.innerWidth > 0 && window.innerHeight > 0;
  }

  function viewportIntersection(rect) {
    const left = Math.max(0, rect.left);
    const right = Math.min(window.innerWidth, rect.right);
    const top = Math.max(0, rect.top);
    const bottom = Math.min(window.innerHeight, rect.bottom);
    return right > left && bottom > top ? {left, right, top, bottom} : null;
  }

  function hasVisibleHit(element) {
    if (!viewportAvailable() || !viewportIntersection(element.getBoundingClientRect())) return false;
    // Inline links can wrap or overlap a sticky header. Check clipped client boxes
    // and require an actual hit on the element (or its descendant) at every action.
    for (const rect of Array.from(element.getClientRects()).slice(0, 12)) {
      const visible = viewportIntersection(rect);
      if (!visible) continue;
      const {left, right, top, bottom} = visible;
      for (const [x, y] of [[0.5, 0.5], [0.25, 0.25], [0.75, 0.25], [0.25, 0.75], [0.75, 0.75]]) {
        const hit = document.elementFromPoint(left + (right - left) * x, top + (bottom - top) * y);
        if (hit && element.contains(hit)) return true;
      }
    }
    return false;
  }

  function targetLabel(element) {
    const raw = [element.innerText, element.getAttribute("aria-label"), element.getAttribute("title")];
    for (const candidate of raw) {
      const text = (candidate || "").slice(0, 180).replace(/\s+/g, " ").trim();
      if (text) return text;
    }
    return "";
  }

  function describe(element) {
    if (!element.isConnected || element.ownerDocument !== document ||
        element.closest(actionExcluded) || element.querySelector(labelExcluded) ||
        element.getAttribute("aria-disabled") === "true" ||
        !viewportIntersection(element.getBoundingClientRect())) return null;
    for (let node = element; node; node = node.parentElement) {
      const style = window.getComputedStyle(node);
      if (style.visibility !== "visible" || style.display === "none" || style.opacity === "0" ||
          style.contentVisibility === "hidden") return null;
    }
    if (!hasVisibleHit(element)) return null;
    const label = targetLabel(element);
    if (!label) return null;
    if (element instanceof HTMLAnchorElement && element.hasAttribute("href") &&
        !element.hasAttribute("download") && !element.hasAttribute("ping")) {
      const target = element.getAttribute("target") ?? document.querySelector("base[target]")?.getAttribute("target");
      if (target && target.toLowerCase() !== "_self") return null;
      let url;
      try { url = new URL(element.href); } catch (_) { return null; }
      if (url.protocol !== "https:" || url.origin !== location.origin || url.username || url.password) return null;
      return {kind: "link", label, href: url.href};
    }
    if (element instanceof HTMLButtonElement && element.getAttribute("type")?.toLowerCase() === "button" &&
        !element.form && !element.matches(":disabled") && !element.hasAttribute("formaction") &&
        !element.hasAttribute("commandfor")) return {kind: "button", label, href: null};
    return null;
  }

  function targets() {
    if (!document.body || document.readyState === "loading") {
      return {entries: [], targetState: "document_not_ready"};
    }
    if (!viewportAvailable()) return {entries: [], targetState: "viewport_unavailable"};
    if (location.protocol !== "https:" || document.designMode === "on") {
      return {entries: [], targetState: "no_safe_visible_targets"};
    }
    const entries = [];
    const candidates = document.querySelectorAll("a[href],button[type='button' i]");
    const deadline = performance.now() + 100;
    // Offscreen candidates no longer use up the original 250-node budget immediately.
    for (let index = 0; index < Math.min(750, candidates.length) && entries.length < 24 && performance.now() < deadline; index++) {
      const element = candidates[index];
      const detail = describe(element);
      if (detail) entries.push({element, ...detail});
    }
    return {entries, targetState: entries.length ? "available" : "no_safe_visible_targets"};
  }

  function handle(message) {
    switch (message.op) {
      case undefined:
        return {body: bodyText()};
      case "barrier":
        latest = null;
        return {barrier: message.id};
      case "snapshot": {
        if (typeof message.snapshot !== "string" || message.snapshot.length !== 36) return null;
        const {entries, targetState} = targets();
        latest = {id: message.snapshot, entries};
        return {body: bodyText(), targets: entries.map(({kind, label}) => ({kind, label})), targetState};
      }
      case "scroll": {
        const delta = message.deltaY;
        if (!Number.isInteger(delta) || delta === 0 || Math.abs(delta) > 1000 ||
            !Number.isFinite(message.expiresAt) || Date.now() >= message.expiresAt) return {ok: false};
        latest = null;
        window.scrollBy({top: delta, left: 0, behavior: "instant"});
        return {ok: true};
      }
      case "click": {
        const snapshot = latest;
        latest = null;
        if (!snapshot || snapshot.id !== message.snapshot || !Number.isInteger(message.target) ||
            !Number.isFinite(message.expiresAt) || Date.now() >= message.expiresAt || document.designMode === "on") return {ok: false};
        const original = snapshot.entries[message.target];
        const current = original && describe(original.element);
        if (!current || current.kind !== original.kind || current.label !== original.label ||
            current.href !== original.href || Date.now() >= message.expiresAt) return {ok: false};
        if (current.kind === "link") location.assign(current.href);
        else original.element.click();
        return {ok: true};
      }
      default:
        return null;
    }
  }

  function connect() {
    if (active) return;
    const port = browser.runtime.connectNative("jianEcosystemRead");
    active = port;
    port.onDisconnect.addListener(() => {
      if (active !== port) return;
      active = null;
      latest = null;
      if (++retryCount <= 4) retryTimer = setTimeout(connect, 180 * retryCount);
    });
    port.onMessage.addListener(message => {
      if (active !== port || !message || (message.op !== "barrier" && message.url !== location.href) || typeof message.id !== "string" ||
          message.id.length !== 36) return;
      const result = handle(message);
      if (result && active === port && (message.op === "barrier" || message.url === location.href)) {
        port.postMessage({id: message.id, url: location.href, ...result});
      }
    });
  }

  window.addEventListener("pagehide", () => {
    latest = null;
    clearTimeout(retryTimer);
    const port = active;
    active = null;
    if (port) port.disconnect();
  });
  window.addEventListener("scroll", () => { latest = null; }, true);
  window.addEventListener("pageshow", () => {
    retryCount = 0;
    connect();
  });
  connect();
})();
