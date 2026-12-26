// Turns the service worker off (ADR 0078): copy this file over public/sw.js and deploy.
// Each browser removes the worker and its saved page on its next visit.
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((names) => Promise.all(names.filter((n) => n.startsWith("iron-shell-")).map((n) => caches.delete(n))))
      .then(() => self.registration.unregister()),
  );
});
