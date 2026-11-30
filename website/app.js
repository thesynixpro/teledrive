/*
 * TeleDrive - Aprax — static site behaviour.
 *
 * No framework and no build step. This file does three small, honest things:
 *   1. points every "download" button at the latest published APK asset;
 *   2. fills in the version line on the hero, read from the public GitHub API;
 *   3. reveals cards as they scroll into view.
 *
 * If the GitHub API is unavailable (offline or rate-limited) the site still works:
 * the buttons fall back to the releases page and the version line simply stays hidden.
 */
(function () {
  "use strict";

  var REPO = "thesynixpro/teledrive";
  var API = "https://api.github.com/repos/" + REPO + "/releases/latest";
  var RELEASES_PAGE = "https://github.com/" + REPO + "/releases";
  var APK_FALLBACK = RELEASES_PAGE + "/latest";

  var downloadLinks = document.querySelectorAll("[data-download]");
  var versionLine = document.querySelector("[data-version-line]");

  function formatBytes(bytes) {
    if (!bytes || bytes <= 0) return "";
    var units = ["B", "KB", "MB", "GB"];
    var i = 0;
    var value = bytes;
    while (value >= 1024 && i < units.length - 1) {
      value /= 1024;
      i += 1;
    }
    var rounded = value >= 10 || i === 0 ? Math.round(value) : value.toFixed(1);
    return rounded + " " + units[i];
  }

  function setDownloadTarget(href) {
    for (var i = 0; i < downloadLinks.length; i++) {
      downloadLinks[i].setAttribute("href", href);
    }
  }

  function pickApkAsset(release) {
    if (!release || !release.assets || !release.assets.length) return null;
    for (var i = 0; i < release.assets.length; i++) {
      var asset = release.assets[i];
      if (asset && asset.name && /\.apk$/i.test(asset.name)) return asset;
    }
    return null;
  }

  function applyRelease(release) {
    var apk = pickApkAsset(release);
    setDownloadTarget(apk && apk.browser_download_url ? apk.browser_download_url : APK_FALLBACK);

    if (!versionLine || !release || !release.tag_name) return;
    var parts = [release.tag_name];
    if (apk && apk.size) {
      var size = formatBytes(apk.size);
      if (size) parts.push(size);
    }
    if (release.published_at) {
      var date = new Date(release.published_at);
      if (!isNaN(date.getTime())) {
        parts.push("released " + date.toISOString().slice(0, 10));
      }
    }
    versionLine.textContent = "Latest release · " + parts.join(" · ");
    versionLine.hidden = false;
  }

  function loadLatest() {
    if (typeof fetch !== "function") return;
    downloadLinks.length && setDownloadTarget(APK_FALLBACK);
    fetch(API, { headers: { Accept: "application/vnd.github+json" } })
      .then(function (response) {
        if (!response.ok) throw new Error("release lookup failed: " + response.status);
        return response.json();
      })
      .then(applyRelease)
      .catch(function () {
        // Stay quiet: the releases page link is already a valid target.
      });
  }

  function setupReveal() {
    var targets = document.querySelectorAll(".card, .screen-card, .step, .panel, .requirements");
    if (!targets.length) return;

    if (!("IntersectionObserver" in window)) return;

    var observer = new IntersectionObserver(
      function (entries) {
        entries.forEach(function (entry) {
          if (entry.isIntersecting) {
            entry.target.classList.add("is-visible");
            observer.unobserve(entry.target);
          }
        });
      },
      { rootMargin: "0px 0px -8% 0px", threshold: 0.08 }
    );

    for (var i = 0; i < targets.length; i++) {
      targets[i].classList.add("reveal");
      observer.observe(targets[i]);
    }
  }

  function setupSmoothAnchors() {
    var anchors = document.querySelectorAll('a[href^="#"]');
    for (var i = 0; i < anchors.length; i++) {
      anchors[i].addEventListener("click", function (event) {
        var id = this.getAttribute("href");
        if (!id || id === "#") return;
        var target = document.querySelector(id);
        if (!target) return;
        event.preventDefault();
        target.scrollIntoView({ behavior: "smooth", block: "start" });
        if (history.replaceState) history.replaceState(null, "", id);
      });
    }
  }

  function init() {
    loadLatest();
    setupReveal();
    setupSmoothAnchors();
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", init);
  } else {
    init();
  }
})();
