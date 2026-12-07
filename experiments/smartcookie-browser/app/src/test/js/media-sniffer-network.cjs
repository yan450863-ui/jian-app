const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const hooks = new Map();
const events = names => Object.fromEntries(names.map(name => [name, {
  addListener(handler) { hooks.set(name, handler); },
}]));
let beforeFrames = () => {};
let currentFrames = [];
let sendToFrame = () => undefined;
const browser = {
  webNavigation: {
    ...events(['onBeforeNavigate', 'onCommitted', 'onHistoryStateUpdated', 'onReferenceFragmentUpdated']),
    getAllFrames: async () => { beforeFrames(); return currentFrames; },
  },
  webRequest: events(['onBeforeRequest', 'onBeforeSendHeaders', 'onResponseStarted', 'onErrorOccurred']),
  tabs: {...events(['onRemoved']), sendMessage: async (tabId, message, {frameId}) => sendToFrame(tabId, frameId, message)},
  runtime: events(['onMessage']),
};
const asset = path.join(__dirname, '..', '..', 'main', 'assets', 'extensions', 'jian-media-sniffer', 'network.js');
vm.runInNewContext(fs.readFileSync(asset, 'utf8'), {browser, URL, setTimeout, clearTimeout});

const page = 'https://fixture.invalid/watch';
const sender = {url: page, frameId: 0, tab: {id: 1, incognito: false}};
const audio = 'https://fixture.invalid/short.mp3';
const playing = {src: audio, audio: true, playing: true, duration: 15};
let sequence = 0;

function request(url, mime, filename) {
  const responseHeaders = [{name: 'Content-Type', value: mime}];
  if (filename) responseHeaders.push({name: 'Content-Disposition', value: `inline; filename="${filename}"`});
  const event = {tabId: 1, frameId: 0, documentUrl: page, requestId: String(++sequence),
    url, method: 'GET', statusCode: 200, type: 'xmlhttprequest', responseHeaders};
  hooks.get('onBeforeRequest')(event);
  hooks.get('onResponseStarted')(event);
}

function populate() {
  beforeFrames = () => {};
  const navigation = {tabId: 1, frameId: 0, url: page};
  hooks.get('onBeforeNavigate')(navigation);
  hooks.get('onCommitted')(navigation);
  for (let index = 0; index < 50; index++) {
    request(`https://fixture.invalid/stream-${index}.m3u8`, 'application/vnd.apple.mpegurl');
  }
}

const snapshot = (samples = [], focusUrl) => hooks.get('onMessage')({kind: 'snapshot', page, samples, focusUrl}, sender);
const playback = (kind, fields = {}) => hooks.get('onMessage')({kind, page, ...fields}, sender);

(async () => {
  populate();
  const full = await snapshot([playing]);
  assert.equal(full.media.length, 20);
  assert.equal(full.media[0].url, audio);
  assert.equal(full.media[0].kind, 'Audio');
  assert.equal(full.media[0].playing, true);
  assert.equal((await snapshot()).media.some(item => item.url === audio), false);
  console.log('PASS: active audio survives the current snapshot without growing the persistent pool');

  populate();
  const selectedUrl = 'https://fixture.invalid/media?episode=2';
  const pausedVideo = {src: `${selectedUrl}#t=5`, ready: true, playing: false, duration: 15};
  const anotherVideo = {src: 'https://fixture.invalid/media?episode=1', ready: true, playing: true};
  request(selectedUrl, 'video/mp4');
  assert.equal((await snapshot([pausedVideo])).media.some(item => item.url === selectedUrl), false);
  assert.equal(JSON.stringify((await snapshot([anotherVideo, pausedVideo], selectedUrl)).media),
    JSON.stringify([{url: selectedUrl, kind: 'Video', playing: false, contentType: 'video/mp4'}]));
  assert.equal((await snapshot([anotherVideo], selectedUrl)).media.length, 0);
  assert.equal((await snapshot([{...pausedVideo, ready: false}], selectedUrl)).media.length, 0);
  assert.equal((await snapshot([{...pausedVideo, audio: true}], selectedUrl)).media.length, 0);
  assert.equal(await snapshot([pausedVideo], 'blob:https://fixture.invalid/media'), null);
  console.log('PASS: the selected paused video bypasses ranking but must still be loaded at the exact URL');

  populate();
  const frameUrl = 'https://player.invalid/embed';
  const frameSource = {...pausedVideo, mime: 'application/vnd.apple.mpegurl'};
  currentFrames = [{frameId: 2, url: frameUrl}];
  sendToFrame = (tabId, frameId, message) => {
    assert.equal(tabId, 1);
    assert.equal(frameId, 2);
    assert.equal(message.focusUrl, selectedUrl);
    return {url: frameUrl, samples: [frameSource]};
  };
  request(selectedUrl, 'text/plain');
  assert.equal((await snapshot([], selectedUrl)).media[0].kind, 'HLS');
  request(selectedUrl, 'text/html');
  assert.equal((await snapshot([], selectedUrl)).media.length, 0);
  sendToFrame = () => ({url: frameUrl, samples: [{src: anotherVideo.src, encrypted: true}]});
  const protectedFocus = await snapshot([pausedVideo], selectedUrl);
  assert.equal(protectedFocus.protected, true);
  assert.equal(protectedFocus.media.length, 0);
  currentFrames = [];
  sendToFrame = () => undefined;
  console.log('PASS: an exact HLS source in an embedded frame still respects response type and page protection');

  populate();
  const extensionless = 'https://fixture.invalid/manifest?token=sample';
  const activeHls = {src: extensionless, playing: true, ready: true, mime: 'application/vnd.apple.mpegurl'};
  request(extensionless, 'application/octet-stream');
  assert.equal((await snapshot([activeHls])).media[0].kind, 'HLS');
  assert.equal((await snapshot([activeHls])).media[0].url, extensionless);
  request(extensionless, 'video/mp4');
  assert.equal((await snapshot([activeHls])).media[0].kind, 'Video');
  request(extensionless, 'application/json');
  assert.equal((await snapshot([activeHls])).media.some(item => item.url === extensionless), false);
  const notLoaded = {...activeHls, ready: false};
  assert.equal((await snapshot([{...notLoaded, src: `${extensionless}-unready`}])).media[0].kind, 'Video');
  console.log('PASS: a loaded extensionless HLS hint fills in generic MIME but never overrides a definitive response');

  populate();
  request(extensionless, 'text/plain; charset=utf-8');
  assert.equal((await snapshot([activeHls])).media[0].kind, 'HLS');
  assert.equal((await snapshot([activeHls])).media[0].url, extensionless);
  const pausedPlain = (await snapshot([{...activeHls, playing: false, duration: 60}])).media.find(item => item.url === extensionless);
  assert.equal(pausedPlain?.kind, 'HLS');
  assert.equal(pausedPlain.playing, false);
  assert.equal((await snapshot([notLoaded])).media.some(item => item.url === extensionless), false);
  assert.equal((await snapshot([{...activeHls, mime: ''}])).media.some(item => item.url === extensionless), false);
  assert.equal((await snapshot()).media.some(item => item.url === extensionless), false);
  request(extensionless, 'text/plain', 'clip.mp4');
  assert.equal((await snapshot([activeHls])).media.some(item => item.url === extensionless), false);
  console.log('PASS: a plain-text URL is listed only while an exactly matching loaded HLS source is sampled');

  populate();
  beforeFrames = () => request(extensionless, 'text/plain');
  assert.equal((await snapshot([activeHls])).media[0].kind, 'HLS');
  beforeFrames = () => request(extensionless, 'text/html');
  assert.equal((await snapshot([activeHls])).media.some(item => item.url === extensionless), false);
  beforeFrames = () => request(extensionless, 'video/mp4');
  assert.equal((await snapshot([activeHls])).media[0].kind, 'Video');
  console.log('PASS: a response received while scanning takes precedence over the sampled hint');

  populate();
  request(extensionless, 'application/json');
  for (let index = 0; index < 130; index++) {
    request(`https://fixture.invalid/late-${index}.m3u8`, 'application/vnd.apple.mpegurl');
  }
  assert.equal((await snapshot([activeHls])).media.some(item => item.url === extensionless), false);
  console.log('PASS: bursts of media responses do not evict a known non-media response');

  populate();
  beforeFrames = () => request(audio, 'application/json');
  const rejected = await snapshot([playing]);
  assert.equal(rejected.media.some(item => item.url === audio), false);
  console.log('PASS: an intervening non-media response still removes the candidate');

  populate();
  beforeFrames = () => hooks.get('onMessage')(
    {kind: 'player', page, sample: {src: audio, encrypted: true}}, sender,
  );
  const protectedResult = await snapshot([playing]);
  assert.equal(protectedResult.protected, true);
  assert.equal(protectedResult.media.length, 0);
  assert.equal(protectedResult.pieces.length, 0);
  console.log('PASS: protected playback still yields no media or parts');

  populate();
  currentFrames = [{frameId: 2, url: 'https://player.invalid/embed'}];
  const normal = {id: 'top-video', playing: false, playedAt: 0, video: true};
  const active = {id: 'frame-audio', playing: true, playedAt: 10, video: false};
  const last = {id: 'frame-video', playing: false, playedAt: 0, video: true};
  const controlled = [];
  sendToFrame = (tabId, frameId, message) => {
    assert.equal(tabId, 1);
    if (message.kind === 'queryPlayers') return frameId === 2 ? [active, last] : [normal];
    controlled.push({frameId, id: message.playerId, command: message.command});
    return message.playerId === last.id && frameId === 2 ? {player: last} : {error: 'changed'};
  };
  const choices = (await playback('queryPlayback')).players;
  assert.equal(choices.map(player => `${player.frameId}:${player.id}`).join(), '2:frame-audio,0:top-video,2:frame-video');
  const chosen = await playback('controlPlayback', {frameId: '2', playerId: last.id, command: 'status'});
  assert.equal(chosen.player.frameId, '2');
  assert.equal(chosen.player.id, last.id);
  assert.deepEqual(controlled, [{frameId: 2, id: last.id, command: 'status'}]);
  console.log('PASS: choices include multiple players per frame and commands reach only the chosen frame');

  sendToFrame = (tabId, frameId, message) => {
    assert.equal(tabId, 1);
    assert.equal(frameId, 2);
    assert.equal(message.playerId, last.id);
    assert.equal(message.command, 'qualityStatus');
    return {player: {...last, id: 'new-video'}, previousPlayerId: last.id};
  };
  const replacement = await playback('controlPlayback', {frameId: '2', playerId: last.id, command: 'qualityStatus'});
  assert.equal(replacement.previousPlayerId, last.id);
  assert.equal(replacement.player.id, 'new-video');
  assert.equal(replacement.player.frameId, '2');
  console.log('PASS: a quality confirmation preserves the previous ID and exact frame');

  sendToFrame = (tabId, frameId) => (frameId === 2 ? [active] : Array.from({length: 12}, (_, index) => (
    {...normal, id: `top-${index}`})));
  const capped = (await playback('queryPlayback')).players;
  assert.equal(capped.length, 8);
  assert.equal(capped[0].id, active.id);
  beforeFrames = () => hooks.get('onBeforeNavigate')({tabId: 1, frameId: 0, url: page});
  assert.equal((await playback('queryPlayback')).error, 'changed');
  console.log('PASS: ranked results stay bounded and discard a query interrupted by navigation');

  populate();
  sendToFrame = () => ({player: last, downloadUrl: `${page}.mp4`});
  const download = () => playback('controlPlayback', {frameId: '2', playerId: last.id, command: 'downloadSource'});
  assert.equal((await download()).downloadUrl, `${page}.mp4`);
  hooks.get('onMessage')({kind: 'player', page, sample: {src: audio, encrypted: true}}, sender);
  const blocked = await download();
  assert.equal(blocked.error, 'downloadUnavailable');
  assert.equal(blocked.downloadUrl, undefined);
  console.log('PASS: a protected page suppresses the exact-player download response');

  populate();
  const namedUrl = 'https://fixture.invalid/asset?ticket=a%2Fb';
  const named = {tabId: 1, frameId: 0, documentUrl: page, requestId: 'named', url: namedUrl,
    method: 'GET', statusCode: 200, type: 'media',
    requestHeaders: [{name: 'Referer', value: page}, {name: 'Cookie', value: 'not-exported'}],
    responseHeaders: [{name: 'Content-Type', value: 'video/mp4'},
      {name: 'Content-Disposition', value: "inline; filename*=UTF-8''%E6%BC%94%E7%A4%BA%20Film.MP4"}]};
  hooks.get('onBeforeRequest')(named);
  hooks.get('onBeforeSendHeaders')(named);
  hooks.get('onResponseStarted')(named);
  const namedResult = (await snapshot([{src: namedUrl, ready: true, playing: true, duration: 60}], namedUrl)).media[0];
  assert.equal(namedResult.url, namedUrl);
  assert.equal(namedResult.fileName, '演示 Film.MP4');
  assert.equal(namedResult.contentType, 'video/mp4');
  assert.equal(namedResult.referrerUrl, page);
  assert.equal(JSON.stringify(namedResult).includes('not-exported'), false);
  console.log('PASS: response names retain case and Unicode, query and observed Referer reach downloads without cookies');

  populate();
  hooks.get('onBeforeRequest')({...named, incognito: true});
  hooks.get('onBeforeSendHeaders')({...named, incognito: true});
  hooks.get('onResponseStarted')({...named, incognito: true});
  assert.equal((await snapshot()).media.some(item => item.url === namedUrl), false);
  request(namedUrl, 'video/mp4', 'Fresh.mp4');
  const fresh = (await snapshot([{src: namedUrl, ready: true, playing: true}], namedUrl)).media[0];
  assert.equal(fresh.fileName, 'Fresh.mp4');
  assert.equal(fresh.referrerUrl, undefined);
  console.log('PASS: private requests are excluded and absent Referer is not invented or reused');
})().catch(error => { console.error(error); process.exitCode = 1; });
