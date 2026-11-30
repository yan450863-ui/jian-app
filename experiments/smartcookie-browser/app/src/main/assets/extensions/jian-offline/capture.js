// SPDX-License-Identifier: Apache-2.0
(() => {
  "use strict";
  let port;
  const MAX_HTML = 320000;
  const MAX_IMAGE = 120000;
  const MAX_IMAGES = 6;

  function inlineImage(image) {
    if (!image || !image.complete || image.naturalWidth < 32 || image.naturalHeight < 24) return "";
    const canvas = document.createElement("canvas");
    const scale = Math.min(1, 1000 / Math.max(image.naturalWidth, image.naturalHeight));
    canvas.width = Math.max(1, Math.round(image.naturalWidth * scale));
    canvas.height = Math.max(1, Math.round(image.naturalHeight * scale));
    try {
      const context = canvas.getContext("2d", {alpha: false});
      context.fillStyle = "#fff";
      context.fillRect(0, 0, canvas.width, canvas.height);
      context.drawImage(image, 0, 0, canvas.width, canvas.height);
      const data = canvas.toDataURL("image/jpeg", 0.74);
      return data.length <= MAX_IMAGE && data.startsWith("data:image/jpeg;base64,") ? data : "";
    } catch (_) {
      return "";
    }
  }

  function capture() {
    if (document.contentType !== "text/html" || !document.body ||
        document.getElementsByTagName("*").length > 35000) return null;
    const article = new Readability(document.cloneNode(true), {maxElemsToParse: 35000}).parse();
    if (!article || article.length < 80 || article.content.length > MAX_HTML) return null;
    // A template stays inert. Only the live page's already loaded images are candidates.
    const template = document.createElement("template");
    template.innerHTML = article.content;
    const loaded = new Map();
    for (const image of document.images) {
      if (image.complete && image.naturalWidth > 0) {
        if (image.currentSrc) loaded.set(image.currentSrc, image);
        if (image.src) loaded.set(image.src, image);
      }
      if (loaded.size > 800) break;
    }
    let imageCount = 0;
    let attempts = 0;
    for (const item of template.content.querySelectorAll("img")) {
      let url;
      try { url = new URL(item.getAttribute("src") || "", document.baseURI).href; } catch (_) {}
      const source = loaded.get(url);
      const data = source && imageCount < MAX_IMAGES && attempts++ < 18 ? inlineImage(source) : "";
      item.removeAttribute("srcset");
      if (data) {
        item.setAttribute("src", data);
        imageCount++;
      } else {
        const alt = (item.getAttribute("alt") || "").trim();
        item.replaceWith(document.createTextNode(alt));
      }
    }
    return {title: (article.title || document.title || "").slice(0, 300), html: template.innerHTML};
  }

  function connect() {
    if (port) return;
    const target = browser.runtime.connectNative("jianOffline");
    port = target;
    target.onDisconnect.addListener(() => { if (port === target) port = null; });
    target.onMessage.addListener(message => {
      if (!message || message.action !== "capture" || typeof message.id !== "string") return;
      const url = location.href;
      if (url !== message.url) {
        target.postMessage({id: message.id, url, ok: false});
        return;
      }
      let article;
      try { article = capture(); } catch (_) {}
      target.postMessage(article ? {id: message.id, url, ok: true, ...article} : {id: message.id, url, ok: false});
    });
  }

  addEventListener("pagehide", () => { if (port) { port.disconnect(); port = null; } });
  addEventListener("pageshow", connect);
  connect();
})();
