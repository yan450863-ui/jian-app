const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

class Media {
  constructor(src = '', paused = true) {
    Object.assign(this, {currentSrc: src, localName: 'video', paused, readyState: src ? 1 : 0,
      isConnected: true, playbackRate: 1, currentTime: 0, duration: 60, seekable: {length: 0}, children: [], muted: false, volume: 0.4});
    this.listeners = new Map();
  }

  addEventListener(type, listener) { this.listeners.set(type, listener); }
  getRootNode() { return this.root; }
  hasAttribute(name) { return name === 'src' && Object.hasOwn(this, 'src'); }
  removeEventListener(type, listener) {
    if (this.listeners.get(type) === listener) this.listeners.delete(type);
  }
  emit(type, isTrusted = true) { this.listeners.get(type)?.({type, isTrusted, target: this}); }
}

function root(media = [], elements = []) {
  const listeners = new Map();
  return {
    elements,
    listeners,
    querySelectorAll: () => media,
    addEventListener(type, listener) {
      assert(!listeners.has(type));
      listeners.set(type, listener);
    },
  };
}

const origin = 'https://fixture.invalid';
const playing = new Media(`${origin}/active.mp4`, false);
const nestedRoot = root([playing]);
const publicRoot = root([], [{shadowRoot: nestedRoot}]);
const ordinaryMedia = Array.from({length: 40}, (_, index) => new Media(`${origin}/idle-${index}.mp4`));
const closedMedia = new Media(`${origin}/closed.mp4`, false);
const closedHost = {shadowRoot: null, inaccessibleRoot: root([closedMedia])};
const document = root([...ordinaryMedia, new Media()], [{shadowRoot: publicRoot}, closedHost]);
for (const media of [playing, closedMedia, ...ordinaryMedia]) media.ownerDocument = document;
for (const media of ordinaryMedia) media.root = document;
playing.root = nestedRoot;
closedMedia.root = closedHost.inaccessibleRoot;
document.createTreeWalker = source => {
  const elements = source.elements.values();
  return {nextNode: () => elements.next().value ?? null};
};

let onMessage;
const reported = [];
const browser = {runtime: {
  onMessage: {addListener(listener) { onMessage = listener; }},
  sendMessage: async message => { reported.push(message); },
}};
const asset = path.join(__dirname, '..', '..', 'main', 'assets', 'extensions', 'jian-media-sniffer', 'player.js');
const pageListeners = new Map();
vm.runInNewContext(fs.readFileSync(asset, 'utf8'), {
  window: {top: {}}, document, browser, NodeFilter: {SHOW_ELEMENT: 1}, URL, setTimeout, clearTimeout,
  addEventListener(type, listener) {
    if (!pageListeners.has(type)) pageListeners.set(type, new Set());
    pageListeners.get(type).add(listener);
  },
  removeEventListener(type, listener) { pageListeners.get(type)?.delete(listener); },
  crypto: {getRandomValues: values => values}, location: {href: `${origin}/watch`}, HTMLMediaElement: Media,
});

const snapshot = focusUrl => onMessage({kind: 'queryMediaSamples', focusUrl});
const queryPlayers = () => onMessage({kind: 'queryPlayers'});
const queryPlayer = async () => (await queryPlayers())[0];
const control = (player, command, value) => onMessage({kind: 'controlPlayer', playerId: player.id, command, value});

(async () => {
  const first = await snapshot();
  assert.equal(first.samples.length, 24);
  assert.equal(first.samples[0].src, playing.currentSrc);
  assert.equal(first.samples[0].playing, true);
  assert.equal(first.samples[1].src, ordinaryMedia[0].currentSrc);
  assert(!first.samples.some(sample => sample.src === ''));
  console.log('PASS: public nested players outrank idle media without growing the result cap');

  const laterVideo = ordinaryMedia.at(-1);
  const laterUrl = laterVideo.currentSrc;
  laterVideo.currentSrc = `${laterUrl}#t=20`;
  const focused = (await snapshot(laterUrl)).samples;
  assert.equal(focused.length, 1);
  assert.equal(focused[0].src, laterVideo.currentSrc);
  assert.equal(focused[0].playing, false);
  assert.equal((await snapshot(`${laterUrl}?variant=other`)).samples.length, 0);
  laterVideo.currentSrc = laterUrl;
  console.log('PASS: exact sampling finds a loaded paused source beyond the normal per-frame cap');

  const previousSource = playing.currentSrc;
  const hls = `${origin}/manifest?token=sample`;
  playing.currentSrc = hls;
  playing.children = [
    {localName: 'source', src: `${origin}/manifest?token=other`, type: 'video/mp4'},
    {localName: 'source', src: hls, type: 'Application/Vnd.Apple.Mpegurl; charset=utf-8'},
  ];
  assert.equal((await snapshot()).samples[0].mime, 'application/vnd.apple.mpegurl');
  playing.children.push({localName: 'source', src: hls, type: 'video/mp4'});
  assert.equal((await snapshot()).samples[0].mime, '');
  playing.children.pop();
  playing.currentSrc = `${origin}/manifest?token=replacement`;
  assert.equal((await snapshot()).samples[0].mime, '');
  playing.currentSrc = hls;
  playing.src = hls;
  assert.equal((await snapshot()).samples[0].mime, '');
  delete playing.src;
  playing.readyState = 0;
  assert.equal((await snapshot()).samples[0].mime, '');
  playing.readyState = 1;
  playing.currentSrc = previousSource;
  playing.children = [];
  console.log('PASS: MIME is sampled only for the exact, loaded child source and does not follow source changes');

  const encrypted = new Media(`${origin}/encrypted.mp4`, false);
  const encryptedRoot = root([encrypted]);
  document.elements.push({shadowRoot: encryptedRoot});
  encrypted.mediaKeys = {};
  assert.equal((await snapshot()).samples[0].encrypted, true);
  assert.equal((await snapshot(laterUrl)).samples[0].encrypted, true);
  encrypted.mediaKeys = null;
  const listener = encryptedRoot.listeners.get('encrypted');
  listener({isTrusted: false, type: 'encrypted', target: encrypted});
  assert.equal((await snapshot()).samples[0].encrypted, false);
  listener({isTrusted: true, type: 'encrypted', target: encrypted});
  assert.equal(reported[0].sample.encrypted, true);
  const protectedResult = await snapshot();
  assert.equal(protectedResult.samples.length, 1);
  assert.equal(protectedResult.samples[0].encrypted, true);
  document.elements.pop();
  console.log('PASS: protected media detected by active keys or a trusted root event');

  const shadowPlayer = await queryPlayer();
  assert.equal(shadowPlayer.playing, true);
  assert.equal((await control(shadowPlayer, 'rate', 1.5)).player.rate, 1.5);
  assert.equal(playing.playbackRate, 1.5);
  assert.equal(ordinaryMedia[0].playbackRate, 1);
  assert.equal(closedMedia.playbackRate, 1);
  playing.ownerDocument = {};
  assert.equal((await control(shadowPlayer, 'rate', 2)).error, 'changed');
  assert.equal(playing.playbackRate, 1.5);
  playing.ownerDocument = document;
  playing.root = closedHost.inaccessibleRoot;
  assert.equal((await control(shadowPlayer, 'status')).error, 'changed');
  playing.root = nestedRoot;
  playing.isConnected = false;
  assert.equal((await control(shadowPlayer, 'status')).error, 'changed');
  assert.equal((await queryPlayers()).some(candidate => candidate.id === shadowPlayer.id), false);
  assert(!playing.listeners.has('emptied'));
  assert(!closedMedia.listeners.has('emptied'));
  console.log('PASS: open nested players are controllable; moved, detached and closed-root elements are not');

  const target = ordinaryMedia[0];
  const alternatives = await queryPlayers();
  assert.equal(alternatives.length, 8);
  const [original, second] = alternatives;
  assert.equal((await control(original, 'rate', 1.25)).player.rate, 1.25);
  assert.equal((await control(second, 'rate', 1.5)).player.rate, 1.5);
  assert.equal(target.playbackRate, 1.25);
  assert.equal(ordinaryMedia[1].playbackRate, 1.5);
  assert.equal((await queryPlayers())[1].id, second.id);
  console.log('PASS: same-frame choices keep distinct controls and stable IDs across refresh');

  assert.equal(original.muted, false);
  assert.equal((await control(original, 'mute')).player.muted, true);
  assert.equal((await control(original, 'mute')).player.muted, true);
  assert.equal(target.volume, 0.4);
  assert.equal(target.paused, true);
  assert.equal(ordinaryMedia[1].muted, false);
  assert.equal((await control(original, 'unmute')).player.muted, false);
  target.muted = true;
  assert.equal((await control(original, 'status')).player.muted, true);
  assert.equal((await control(second, 'status')).player.muted, false);
  console.log('PASS: explicit mute and unmute are per-player and follow page changes without changing volume');

  target.emit('emptied', false);
  assert.equal((await control(original, 'status')).player.id, original.id);
  target.emit('emptied');
  assert.equal((await control(original, 'rate', 2)).error, 'changed');
  assert.equal((await control(second, 'status')).player.id, second.id);
  assert.equal(target.playbackRate, 1.25);
  assert(!target.listeners.has('emptied'));
  const reloaded = await queryPlayer();
  assert.notEqual(reloaded.id, original.id);
  assert.equal((await control(reloaded, 'status')).player.id, reloaded.id);
  target.currentSrc = `${origin}/replacement.mp4`;
  assert.equal((await control(reloaded, 'rate', 2)).error, 'changed');
  assert.equal(target.playbackRate, 1.25);
  assert.equal((await control(reloaded, 'unmute')).error, 'changed');
  assert.equal(target.muted, true);
  console.log('PASS: same-URL reload and changed source invalidate the old playback controls');

  const low = target.currentSrc;
  const high = `${origin}/high.mp4?test=1`;
  const qualitySource = (src, quality) => ({localName: 'source', src, dataset: {quality}});
  target.children = [qualitySource(low, '360p'), qualitySource(high, '720p'),
    qualitySource('https://another.invalid/unknown.mp4', '1080p')];
  target.currentTime = 19;
  target.videoHeight = 360;
  const originalQuality = await queryPlayer();
  assert.equal(originalQuality.qualities.join(), '720,360');
  assert.equal((await control(originalQuality, 'quality', 1080)).error, 'unsupported');
  assert.equal((await control(originalQuality, 'quality', 720)).error, 'qualityPending');
  assert.equal(target.src, high);
  assert.equal((await control(originalQuality, 'status')).error, 'changed');
  assert.equal((await control(originalQuality, 'qualityStatus')).error, 'qualityPending');
  assert.equal((await control(second, 'qualityStatus')).error, 'changed');
  assert.equal((await queryPlayers()).some(candidate => candidate.id === originalQuality.id), false);
  target.currentSrc = high;
  target.videoHeight = 720;
  target.currentTime = 0;
  target.emit('loadedmetadata', false);
  assert.equal((await control(originalQuality, 'qualityStatus')).error, 'qualityPending');
  target.emit('loadedmetadata');
  assert.equal(target.currentTime, 19);
  const confirmed = await control(originalQuality, 'qualityStatus');
  assert.equal(confirmed.previousPlayerId, originalQuality.id);
  assert.notEqual(confirmed.player.id, originalQuality.id);
  assert.equal(confirmed.player.quality, 720);
  assert.equal((await control(originalQuality, 'rate', 2)).error, 'changed');
  const newQuality = await queryPlayer();
  assert.equal(newQuality.id, confirmed.player.id);
  assert.equal(newQuality.quality, 720);
  assert.equal((await control(newQuality, 'downloadSource')).downloadUrl, high);
  target.mediaKeys = {};
  assert.equal((await control(newQuality, 'downloadSource')).error, 'downloadUnavailable');
  assert.equal((await control(newQuality, 'status')).player.qualities.length, 0);
  target.mediaKeys = null;
  console.log('PASS: declared quality confirms only the same player and protected video has no download URL');

  assert.equal((await control(newQuality, 'quality', 360)).error, 'qualityPending');
  target.emit('error');
  assert.equal((await control(newQuality, 'qualityStatus')).error, 'qualityFailed');
  target.currentSrc = low;
  target.currentTime = 2;
  target.emit('loadedmetadata');
  assert.equal(target.currentTime, 2);
  assert.equal((await control(newQuality, 'qualityStatus')).error, 'qualityFailed');
  console.log('PASS: late media events cannot restore controls or seek after a failed switch');

  const livePlayer = await queryPlayer();
  const ranges = [[0, 5], [10, 30]];
  target.seekable = {length: ranges.length, start: index => ranges[index][0], end: index => ranges[index][1]};
  target.currentTime = 14;
  assert.equal((await control(livePlayer, 'status')).player.liveLag, null);
  assert.equal((await control(livePlayer, 'goLive')).error, 'unsupported');
  assert.equal(target.currentTime, 14);

  target.duration = Infinity;
  assert.equal((await control(livePlayer, 'status')).player.liveLag, 15.5);
  ranges[1][1] = 36;
  assert.equal((await control(livePlayer, 'goLive')).player.liveLag, 0);
  assert.equal(target.currentTime, 35.5);
  assert.equal(target.paused, true);
  assert.equal(target.muted, true);
  assert.equal(ordinaryMedia[1].currentTime, 0);
  target.currentTime = 35.75;
  assert.equal((await control(livePlayer, 'goLive')).player.liveLag, 0);
  assert.equal(target.currentTime, 35.75);
  console.log('PASS: return to live uses the latest seekable range without rewinding or resuming playback');

  target.seekable = {length: 0};
  assert.equal((await control(livePlayer, 'status')).player.liveLag, null);
  assert.equal((await control(livePlayer, 'goLive')).error, 'unsupported');
  target.seekable = {length: 1, start: () => 10, end: () => Infinity};
  assert.equal((await control(livePlayer, 'goLive')).error, 'unsupported');
  assert.equal((await control(newQuality, 'goLive')).error, 'changed');
  assert.equal(target.currentTime, 35.75);
  target.duration = 60;
  target.seekable = {length: 0};
  console.log('PASS: return to live rejects missing ranges, invalid ranges and stale player IDs');

  const beforeLeaving = await queryPlayer();
  let resolvePlay;
  target.play = () => new Promise(resolve => { resolvePlay = resolve; });
  const pendingPlay = control(beforeLeaving, 'play');
  assert.equal(typeof resolvePlay, 'function');
  for (const listener of pageListeners.get('pagehide')) listener();
  resolvePlay();
  assert.equal((await pendingPlay).error, 'changed');
  assert.equal((await control(beforeLeaving, 'status')).error, 'changed');
  assert.equal((await control(second, 'status')).error, 'changed');
  assert(!target.listeners.has('emptied'));
  assert(!ordinaryMedia[1].listeners.has('emptied'));
  console.log('PASS: a playback reply received after page exit cannot restore stale controls');
})().catch(error => { console.error(error); process.exitCode = 1; });
