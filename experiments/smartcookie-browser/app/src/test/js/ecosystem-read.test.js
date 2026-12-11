const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const vm = require("node:vm");

const source = fs.readFileSync(path.resolve(__dirname,
  "../../ecosystem/assets/extensions/jian-ecosystem-read/read.js"), "utf8");
const id = "01234567-0123-4567-8123-012345678900";

function fixture({width = 360, height = 640, readyState = "complete", specs = [], maxY = 2000,
  scrollY = 0, blockedScroll = false, delayedScroll = false} = {}) {
  const styles = {visibility: "visible", display: "block", opacity: "1", contentVisibility: "visible"};
  const url = new URL("https://example.test/");
  let handler;
  let response;
  let navigation;
  let document;
  class Element {
    constructor(spec) {
      this.spec = spec;
      this.parentElement = null;
      this.isConnected = true;
      this.ownerDocument = document;
      this.innerText = spec.text || "";
      this.rect = spec.rect || {left: 0, top: 0, right: 80, bottom: 40};
      this.matches = selector => selector === ":disabled" && Boolean(spec.disabled);
    }
    getAttribute(name) { return this.spec.attributes?.[name] ?? null; }
    hasAttribute(name) { return this.getAttribute(name) !== null; }
    closest() { return this.spec.inForm ? {} : null; }
    querySelector() { return this.spec.nestedSensitive ? {} : null; }
    getBoundingClientRect() { return this.rect; }
    getClientRects() { return this.spec.rects ?? [this.rect]; }
    contains(candidate) { return candidate === this; }
  }
  class Anchor extends Element {
    constructor(spec) { super(spec); this.href = spec.attributes.href; }
  }
  class Button extends Element {
    constructor(spec) { super(spec); this.form = spec.inForm ? {} : null; this.clicks = 0; }
    click() { this.clicks++; }
  }
  const body = {matches: () => false, childNodes: [{nodeType: 3, data: "Page body exists without targets"}]};
  const window = {
    innerWidth: width, innerHeight: height, scrollX: 0, scrollY, scrollMaxX: 0, scrollMaxY: maxY,
    getComputedStyle: () => styles, addEventListener() {},
    scrollBy({top}) {
      if (blockedScroll) return;
      const move = () => { window.scrollY = Math.max(0, Math.min(maxY, window.scrollY + top)); };
      if (delayedScroll) setTimeout(move, 20); else move();
    },
  };
  window.top = window;
  document = {
    readyState, body, designMode: "off", contentType: "text/html", querySelector: () => null,
    createTreeWalker() { return {nextNode: () => null}; },
    querySelectorAll() { return candidates; },
    elementFromPoint(x, y) {
      return candidates.find(e => !e.spec.occluded && !(e.spec.occludeCenter && x > 35 && x < 45) &&
        e.rect.left <= x && x <= e.rect.right && e.rect.top <= y && y <= e.rect.bottom) || null;
    },
  };
  const candidates = specs.map(spec => spec.attributes?.href ? new Anchor(spec) : new Button(spec));
  const port = {
    onMessage: {addListener: listener => { handler = listener; }}, onDisconnect: {addListener() {}},
    postMessage: message => { response = message; }, disconnect() {},
  };
  vm.runInNewContext(source, {
    window, document, browser: {extension: {inIncognitoContext: false}, runtime: {connectNative: () => port}},
    location: {protocol: url.protocol, origin: url.origin, href: url.href, assign: next => { navigation = next; }},
    URL, HTMLAnchorElement: Anchor, HTMLButtonElement: Button, performance,
    setTimeout, clearTimeout,
    NodeFilter: {FILTER_ACCEPT: 1, FILTER_REJECT: 2, SHOW_ELEMENT: 1}, Node: {TEXT_NODE: 3},
  });
  return {
    async snapshot() {
      await handler({op: "snapshot", id, url: url.href, snapshot: id});
      return JSON.parse(JSON.stringify(response));
    },
    async click(index = 0) {
      await handler({op: "click", id, url: url.href, snapshot: id, target: index, expiresAt: Date.now() + 10_000});
      return {ok: response.ok, navigation};
    },
    async scroll(deltaY, expiresAt = Date.now() + 10_000) {
      await handler({op: "scroll", id, url: url.href, deltaY, expiresAt});
      return JSON.parse(JSON.stringify(response));
    },
    barrier() { return handler({op: "barrier", id, url: url.href}); },
    candidates,
  };
}

test("zero viewport keeps readable body and returns actionable diagnostics, not a synthetic target", async () => {
  const {snapshot} = fixture({width: 0, specs: [{text: "Same origin", attributes: {href: "https://example.test/go"}}]});
  const result = await snapshot();
  assert.equal(result.body, "Page body exists without targets");
  assert.deepEqual(result.targets, []);
  assert.equal(result.targetState, "viewport_unavailable");
});

test("a loading document is distinguished from a genuine zero-target snapshot", async () => {
  assert.equal((await fixture({readyState: "loading"}).snapshot()).targetState, "document_not_ready");
  assert.equal((await fixture().snapshot()).targetState, "no_safe_visible_targets");
});

test("safe label fallback and alternate visible hit recover covered-center controls; movement invalidates a click", async () => {
  const f = fixture({specs: [{occludeCenter: true, attributes: {href: "https://example.test/go", "aria-label": "Open menu"}}]});
  assert.deepEqual((await f.snapshot()).targets, [{kind: "link", label: "Open menu"}]);
  f.candidates[0].spec.occluded = true;
  assert.deepEqual(await f.click(), {ok: false, navigation: undefined});
});

test("offscreen, obscured, out-of-origin and form controls stay unexposed", async () => {
  const specs = [
    {text: "Offscreen", attributes: {href: "https://example.test/go"}, rect: {left: 0, top: 800, right: 80, bottom: 840}},
    {text: "Escaping", attributes: {href: "https://different.test/"}, rect: {left: 0, top: 50, right: 80, bottom: 90}},
    {text: "Payment", inForm: true, attributes: {type: "button"}, rect: {left: 0, top: 100, right: 80, bottom: 140}},
    {text: "Blocked", occluded: true, attributes: {type: "button"}, rect: {left: 0, top: 150, right: 80, bottom: 190}},
  ];
  assert.deepEqual((await fixture({specs}).snapshot()).targets, []);
});

test("offscreen candidates before the fold do not exhaust the old 250-target scan", async () => {
  const specs = Array.from({length: 260}, (_, i) => ({
    text: "Offscreen", attributes: {href: "https://example.test/off/" + i},
    rect: {left: 0, top: 800, right: 80, bottom: 840},
  }));
  specs.push({text: "Onscreen", attributes: {href: "https://example.test/on"}});
  const f = fixture({specs});
  assert.deepEqual((await f.snapshot()).targets, [{kind: "link", label: "Onscreen"}]);
  assert.deepEqual(await f.click(), {ok: true, navigation: "https://example.test/on"});
});

test("snapshot reports actual viewport, position and scroll range", async () => {
  const report = await fixture({width: 375, height: 720, scrollY: 123, maxY: 800}).snapshot();
  assert.equal(report.viewportWidth, 375);
  assert.equal(report.viewportHeight, 720);
  assert.equal(report.scrollY, 123);
  assert.equal(report.scrollMaxY, 800);
});

test("scroll waits for delayed motion and distinguishes bottom/top boundaries", async () => {
  const f = fixture({maxY: 600, delayedScroll: true});
  const moved = await f.scroll(1000);
  assert.equal(moved.scrollState, "moved");
  assert.equal(moved.beforeY, 0);
  assert.equal(moved.afterY, 600);
  assert.equal(moved.maxY, 600);
  assert.equal((await f.scroll(1000)).scrollState, "at_boundary");
  assert.equal((await f.scroll(-1000)).scrollState, "moved");
  assert.equal((await f.scroll(-1000)).scrollState, "at_boundary");
});

test("an ignored scroll inside a scrollable document is not called moved or at boundary", async () => {
  const result = await fixture({scrollY: 100, blockedScroll: true}).scroll(500);
  assert.equal(result.scrollState, "no_movement");
  assert.equal(result.beforeY, result.afterY);
});

test("layout failures return real measurements and do not scroll", async () => {
  const missing = await fixture({width: 0}).scroll(100);
  assert.equal(missing.scrollState, "viewport_unavailable");
  assert.equal(missing.viewportWidth, 0);
  assert.equal(missing.afterY, 0);
  assert.equal((await fixture({readyState: "loading"}).scroll(100)).scrollState, "document_not_ready");
});

test("expired scrolls do not mutate, and a takeover barrier suppresses a pending reply", async () => {
  const f = fixture();
  assert.equal((await f.scroll(100, Date.now() - 1)).ok, false);
  assert.equal((await f.snapshot()).scrollY, 0);
  const scrolling = f.scroll(100);
  await f.barrier();
  assert.equal((await scrolling).barrier, id);
});
