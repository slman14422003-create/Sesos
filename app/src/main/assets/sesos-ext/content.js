(function () {
  if (window.top !== window) return;
  let last = "";
  function report() {
    const u = location.href;
    if (u !== last) {
      last = u;
      try { browser.runtime.sendMessage({ type: "url", url: u, ua: navigator.userAgent }); } catch (e) {}
    }
  }
  report();
  setInterval(report, 400);
  window.addEventListener("popstate", report);
  window.addEventListener("hashchange", report);
  document.addEventListener("visibilitychange", report);
  window.addEventListener("pageshow", report);
  window.addEventListener("focus", report);
})();
