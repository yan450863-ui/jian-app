(() => {
  "use strict";
  if (window.top !== window || browser.extension.inIncognitoContext) return;

  const excluded = "form,input,textarea,select,button,option,script,style,template,noscript,iframe,object,embed,svg,canvas,dialog,[contenteditable],[hidden],[inert],[aria-hidden='true']";
  const limit = 65536;
  let active = null;
  let retryCount = 0;
  let retryTimer = null;
  let latest = null;
  let automationSnapshot = null;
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

  function metrics() {
    const root = document.scrollingElement || document.documentElement;
    const values = {
      viewportWidth: window.innerWidth, viewportHeight: window.innerHeight,
      scrollX: window.scrollX, scrollY: window.scrollY,
      scrollMaxX: Number.isFinite(window.scrollMaxX) ? window.scrollMaxX : root && root.scrollWidth - root.clientWidth,
      scrollMaxY: Number.isFinite(window.scrollMaxY) ? window.scrollMaxY : root && root.scrollHeight - root.clientHeight,
    };
    // Missing or invalid observations stay absent; never invent a successful viewport.
    return Object.fromEntries(Object.entries(values).filter(([, value]) =>
      typeof value === "number" && Number.isFinite(value) && value >= 0));
  }

  function layoutState() {
    if (!document.body || document.readyState === "loading") return "document_not_ready";
    return viewportAvailable() ? null : "viewport_unavailable";
  }

  function nextLayout() {
    return new Promise(resolve => {
      let frame;
      const timer = setTimeout(() => {
        if (frame !== undefined) window.cancelAnimationFrame(frame);
        resolve();
      }, 40);
      if (typeof window.requestAnimationFrame === "function") frame = window.requestAnimationFrame(() => {
        clearTimeout(timer);
        resolve();
      });
    });
  }

  let mutationGeneration = 0;
  async function scroll(message) {
    const delta = message.deltaY;
    if (!Number.isInteger(delta) || delta === 0 || Math.abs(delta) > 1000 ||
        !Number.isFinite(message.expiresAt) || Date.now() >= message.expiresAt) return {ok: false};
    latest = null;
    const generation = ++mutationGeneration;
    const before = metrics();
    const report = (state, after) => ({ok: true, scrollState: state,
      beforeX: before.scrollX, beforeY: before.scrollY, afterX: after.scrollX, afterY: after.scrollY,
      maxX: after.scrollMaxX, maxY: after.scrollMaxY,
      viewportWidth: after.viewportWidth, viewportHeight: after.viewportHeight});
    const unavailable = layoutState();
    if (unavailable) return report(unavailable, before);
    window.scrollBy({top: delta, left: 0, behavior: "instant"});
    let after = metrics();
    let stable = 0;
    const started = performance.now();
    // Observe real layout/scroll state, with a timer fallback when rAF is throttled.
    for (let attempt = 0; attempt < 8; attempt++) {
      await nextLayout();
      if (generation !== mutationGeneration) return null;
      const current = metrics();
      stable = JSON.stringify(current) === JSON.stringify(after) ? stable + 1 : 0;
      after = current;
      if (stable >= 2 && performance.now() - started >= 60) break;
    }
    const changedLayout = layoutState();
    if (changedLayout) return report(changedLayout, after);
    const displacement = after.scrollY - before.scrollY;
    const moved = Number.isFinite(displacement) && Math.abs(displacement) > 0.5 && displacement * delta > 0;
    const boundary = Number.isFinite(after.scrollY) && Number.isFinite(after.scrollMaxY) &&
      (delta < 0 ? after.scrollY <= 0.5 : after.scrollY >= after.scrollMaxY - 0.5);
    return report(moved ? "moved" : Math.abs(displacement) <= 0.5 && boundary ? "at_boundary" : "no_movement", after);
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
    const unavailable = layoutState();
    if (unavailable) return {entries: [], targetState: unavailable};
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
        mutationGeneration++;
        latest = null;
        automationSnapshot = null;
        window.__dshBrowser?.invalidate();
        return {barrier: message.id};
      case "automation_snapshot": {
        const api = window.__dshBrowser;
        if (!api || api.version !== 6 || typeof message.snapshot !== "string" || message.snapshot.length !== 36) return null;
        const options = message.options || {};
        const condition = options.condition;
        const observed = condition ? api.condition(condition.text, condition.elementId ?? null,
          condition.state || "visible", condition.documentId || null) : null;
        if (observed && !observed.ok) return {automation: observed};
        const page = api.snapshot(options.maxChars || 2500, options);
        if (!page.ok) return {automation: page};
        automationSnapshot = {id: message.snapshot, inner: page.snapshotId};
        page.snapshotId = message.snapshot;
        if (observed) page.conditionMet = observed.matched && observed.documentId === page.documentId;
        return {automation: page};
      }
      case "automation_action": {
        const api = window.__dshBrowser;
        const snapshot = automationSnapshot;
        automationSnapshot = null;
        if (!api || !Number.isFinite(message.expiresAt) || Date.now() >= message.expiresAt ||
            document.designMode === "on" || !snapshot || snapshot.id !== message.snapshot) {
          return {automation: {ok: false, code: "stale_snapshot", status: "stale", dispatched: false}};
        }
        if (location.protocol !== "https:") return {automation: {ok: false, code: "https_required", status: "rejected", dispatched: false}};
        if (message.action === "back") {
          api.invalidate();
          window.history.back();
          return {automation: {ok: true, action: "back", status: "dispatched", dispatched: true,
            verified: false, effect: "navigation_pending"}};
        }
        const detail = api.describeTarget(message.target ?? null, snapshot.inner);
        if (!detail.ok) return {automation: detail};
        for (const address of [message.action === "click" ? detail.href : null, message.submit ? detail.formAction : null]) {
          if (!address) continue;
          let target;
          try { target = new URL(address); } catch (_) { return {automation: {ok: false, code: "invalid_url"}}; }
          if (target.protocol !== "https:" || target.username || target.password) {
            return {automation: {ok: false, code: "https_required", status: "rejected", dispatched: false}};
          }
        }
        return {automation: api.act(message.action, message.target ?? null, snapshot.inner, message.value, message.submit === true)};
      }
      case "snapshot": {
        if (typeof message.snapshot !== "string" || message.snapshot.length !== 36) return null;
        const {entries, targetState} = targets();
        latest = {id: message.snapshot, entries};
        return {body: bodyText(), targets: entries.map(({kind, label}) => ({kind, label})), targetState, ...metrics()};
      }
      case "scroll":
        return scroll(message);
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
    port.onMessage.addListener(async message => {
      if (active !== port || !message || (message.op !== "barrier" && message.url !== location.href) || typeof message.id !== "string" ||
          message.id.length !== 36) return;
      const result = await handle(message);
      if (result && active === port && (message.op === "barrier" || message.op === "automation_action" || message.url === location.href)) {
        port.postMessage({id: message.id, url: message.op === "automation_action" ? message.url : location.href, ...result});
      }
    });
  }

  window.addEventListener("pagehide", () => {
    mutationGeneration++;
    latest = null;
    automationSnapshot = null;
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
