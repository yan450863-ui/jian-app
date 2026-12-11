const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const vm = require("node:vm");

const source = fs.readFileSync(path.resolve(__dirname,
  "../../ecosystem/assets/extensions/jian-ecosystem-read/read.js"), "utf8");
const id = "01234567-0123-4567-8123-012345678900";

function fixture({width = 360, height = 640, readyState = "complete", specs = []} = {}) {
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
    innerWidth: width, innerHeight: height, getComputedStyle: () => styles,
    addEventListener() {}, scrollBy() {},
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
    URL, HTMLAnchorElement: Anchor, HTMLButtonElement: Button, performance: {now: () => 0},
    NodeFilter: {FILTER_ACCEPT: 1, FILTER_REJECT: 2, SHOW_ELEMENT: 1}, Node: {TEXT_NODE: 3},
  });
  return {
    snapshot() {
      handler({op: "snapshot", id, url: url.href, snapshot: id});
      return JSON.parse(JSON.stringify(response));
    },
    click(index = 0) {
      handler({op: "click", id, url: url.href, snapshot: id, target: index, expiresAt: Date.now() + 10_000});
      return {ok: response.ok, navigation};
    },
    candidates,
  };
}

test("zero viewport keeps readable body and returns actionable diagnostics, not a synthetic target", () => {
  const {snapshot} = fixture({width: 0, specs: [{text: "Same origin", attributes: {href: "https://example.test/go"}}]});
  const result = snapshot();
  assert.equal(result.body, "Page body exists without targets");
  assert.deepEqual(result.targets, []);
  assert.equal(result.targetState, "viewport_unavailable");
});

test("a loading document is distinguished from a genuine zero-target snapshot", () => {
  assert.equal(fixture({readyState: "loading"}).snapshot().targetState, "document_not_ready");
  assert.equal(fixture().snapshot().targetState, "no_safe_visible_targets");
});

test("safe label fallback and alternate visible hit recover covered-center controls; movement invalidates a click", () => {
  const f = fixture({specs: [{occludeCenter: true, attributes: {href: "https://example.test/go", "aria-label": "Open menu"}}]});
  assert.deepEqual(f.snapshot().targets, [{kind: "link", label: "Open menu"}]);
  f.candidates[0].spec.occluded = true;
  assert.deepEqual(f.click(), {ok: false, navigation: undefined});
});

test("offscreen, obscured, out-of-origin and form controls stay unexposed", () => {
  const specs = [
    {text: "Offscreen", attributes: {href: "https://example.test/go"}, rect: {left: 0, top: 800, right: 80, bottom: 840}},
    {text: "Escaping", attributes: {href: "https://different.test/"}, rect: {left: 0, top: 50, right: 80, bottom: 90}},
    {text: "Payment", inForm: true, attributes: {type: "button"}, rect: {left: 0, top: 100, right: 80, bottom: 140}},
    {text: "Blocked", occluded: true, attributes: {type: "button"}, rect: {left: 0, top: 150, right: 80, bottom: 190}},
  ];
  assert.deepEqual(fixture({specs}).snapshot().targets, []);
});

test("offscreen candidates before the fold do not exhaust the old 250-target scan", () => {
  const specs = Array.from({length: 260}, (_, i) => ({
    text: "Offscreen", attributes: {href: "https://example.test/off/" + i},
    rect: {left: 0, top: 800, right: 80, bottom: 840},
  }));
  specs.push({text: "Onscreen", attributes: {href: "https://example.test/on"}});
  const f = fixture({specs});
  assert.deepEqual(f.snapshot().targets, [{kind: "link", label: "Onscreen"}]);
  assert.deepEqual(f.click(), {ok: true, navigation: "https://example.test/on"});
});
