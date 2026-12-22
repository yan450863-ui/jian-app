// SPDX-License-Identifier: Apache-2.0
// Isolated content-script world. Only the active top document receives native permission.
function jianVideoShortcuts(eligible, activate) {
  let enabled = false, video, host, timeout, frame;
  function hide() {
    clearTimeout(timeout);
    cancelAnimationFrame(frame);
    host?.remove();
    video = host = null;
  }
  function bounds(element) {
    if (!element?.isConnected || document.hidden || document.fullscreenElement || !eligible(element)) return;
    const rect = element.getBoundingClientRect();
    const right = Math.min(rect.right, innerWidth), top = Math.max(0, rect.top);
    if (right - Math.max(0, rect.left) < 180 || Math.min(rect.bottom, innerHeight) - top < 100) return;
    return {right, top};
  }
  function place() {
    frame = 0;
    const box = bounds(video);
    if (!box || !host?.isConnected) return hide();
    host.style.setProperty('top', `${box.top + 8}px`, 'important');
    host.style.setProperty('right', `${innerWidth - box.right + 8}px`, 'important');
  }
  function move() { if (host && !frame) frame = requestAnimationFrame(place); }
  function fade() {
    clearTimeout(timeout);
    timeout = setTimeout(() => { if (!host?.matches(':focus-within')) hide(); }, 4500);
  }
  function show(target) {
    if (!enabled || !(target instanceof HTMLVideoElement) || !bounds(target)) return;
    if (video === target && host?.isConnected) { move(); fade(); return; }
    hide();
    video = target;
    const source = video.currentSrc || video.src;
    host = document.createElement('div');
    host.style.cssText = 'all:initial!important;position:fixed!important;z-index:2147483646!important;display:flex!important;align-items:center!important;background:rgba(20,29,43,.86)!important;border-radius:22px!important;box-shadow:0 2px 8px #0003!important;direction:ltr!important';
    const root = host.attachShadow({mode:'closed'});
    const direct = target.readyState > 0 && /^https?:/i.test(source);
    const actions = direct ? [['preview', '▶ 内置播放'], ['download', '↓ 下载']] : [['choose', '▶ 网页视频']];
    for (const [action, label] of actions) {
      const button = document.createElement('button');
      button.type = 'button';
      button.textContent = label;
      button.style.cssText = 'border:0;background:transparent;color:white;font:600 14px/40px sans-serif;white-space:nowrap;padding:0 12px;cursor:pointer;touch-action:manipulation';
      if (action === 'download') button.style.borderLeft = '1px solid #ffffff42';
      button.addEventListener('click', event => {
        if (!event.isTrusted || !enabled || video !== target || !bounds(target) ||
            source !== (target.currentSrc || target.src)) return hide();
        event.stopPropagation();
        hide();
        activate(target, action);
      });
      root.append(button);
    }
    host.addEventListener('focusout', fade);
    document.documentElement.append(host);
    place();
    fade();
  }
  function interact(event) {
    if (!enabled || !event.isTrusted || event.target === host) return;
    if (event.type === 'pointerup') {
      const videoAtPoint = document.elementsFromPoint(event.clientX, event.clientY)
        .find(element => element instanceof HTMLVideoElement);
      if (videoAtPoint) show(videoAtPoint); else hide();
    } else if (event.type === 'emptied' || event.type === 'encrypted') {
      if (event.target === video) hide();
    } else {
      if (event.type === 'loadedmetadata' && event.target === video) hide();
      show(event.target);
    }
  }
  for (const type of ['pointerup', 'playing', 'pause', 'loadedmetadata', 'emptied', 'encrypted']) {
    addEventListener(type, interact, true);
  }
  addEventListener('resize', move);
  addEventListener('scroll', move, true);
  addEventListener('pagehide', hide);
  document.addEventListener('fullscreenchange', hide);
  document.addEventListener('visibilitychange', hide);
  return allow => {
    if (enabled === allow) return;
    enabled = allow;
    if (!enabled) return hide();
    const candidates = Array.from(document.querySelectorAll('video')).slice(0, 16);
    show(candidates.find(v => !v.paused && bounds(v)) || candidates.find(bounds));
  };
}
