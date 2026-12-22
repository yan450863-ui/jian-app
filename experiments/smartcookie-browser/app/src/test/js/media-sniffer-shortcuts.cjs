// SPDX-License-Identifier: Apache-2.0
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const events = new Map();
class Video {
  currentSrc = 'https://fixture.invalid/movie.mp4';
  readyState = 1;
  isConnected = true;
  getBoundingClientRect() { return {left:10, right:330, top:20, bottom:200}; }
}
const video = new Video();
const buttons = [];
const document = {
  documentElement: {append(el) { el.isConnected = true; }},
  querySelectorAll: () => [video],
  addEventListener() {},
  createElement: () => ({
    style: {setProperty() {}},
    addEventListener(type, cb) { this[type] = cb; },
    attachShadow() { return {append(button) { buttons.push(button); }}; },
    remove() { this.isConnected = false; buttons.length = 0; },
  }),
};
const ctx = {document, HTMLVideoElement: Video, innerWidth: 360, innerHeight: 640,
  clearTimeout() {}, setTimeout() {}, cancelAnimationFrame() {},
  addEventListener(type, action) { events.set(type, action); }};
const asset = path.join(__dirname, '../../main/assets/extensions/jian-media-sniffer/shortcuts.js');
vm.runInNewContext(fs.readFileSync(asset, 'utf8'), ctx);
const actions = [];
const configure = ctx.jianVideoShortcuts(v => !v.encrypted, (v, action) => actions.push(action));
const tap = {isTrusted:true, stopPropagation() {}};
const play = () => events.get('playing')({...tap, type:'playing', target:video});
play();
assert.equal(buttons.length, 0);
configure(true);
assert.equal(buttons.length, 2);
buttons[0].click({isTrusted:false});
assert.deepEqual(actions, []);
play();
video.currentSrc = 'https://fixture.invalid/next.mp4';
buttons[1].click(tap);
assert.deepEqual(actions, []);
play();
buttons[1].click(tap);
play();
buttons[0].click(tap);
video.currentSrc = 'blob:https://fixture.invalid/123';
play();
assert.equal(buttons.length, 1);
buttons[0].click(tap);
assert.deepEqual(actions, ['download', 'preview', 'choose']);
video.encrypted = true;
play();
assert.equal(buttons.length, 0);
video.encrypted = false;
configure(false);
play();
assert.equal(buttons.length, 0);
console.log('PASS: direct, ambiguous, changed, encrypted and disabled video shortcuts');
