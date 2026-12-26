// Shows the saved page shell when the server is slow or unreachable (ADR 0078).
// Do not delete this file: browsers would keep the old worker. Replace it with frontend/sw-off.js.
const SHELL = "iron-shell-v1";
const WAIT_MS = 300;

const assetsIn = (html) => [...html.matchAll(/(?:src|href)="(\/assets\/[^"]+)"/g)].map((m) => m[1]);

/** Saves a page only after every file it names is saved, so a saved page always starts. */
async function saveShell(response) {
  const type = response.headers.get("content-type") ?? "";
  if (!response.ok || !type.startsWith("text/html")) return;
  const html = await response.clone().text();
  const assets = assetsIn(html);
  if (assets.length === 0) return;

  const cache = await caches.open(SHELL);
  // Its name has no hash, so it is fetched again even when the page is unchanged.
  await cache.add("/theme.js");
  const old = await cache.match("/");
  const oldHtml = old ? await old.text() : "";
  if (oldHtml === html) return;
  await cache.addAll(assets);
  await cache.put("/", response);

  // The previous build stays for tabs that are still loading it.
  const keep = new Set(["/", "/theme.js", ...assets, ...assetsIn(oldHtml)]);
  for (const request of await cache.keys()) {
    if (!keep.has(new URL(request.url).pathname)) await cache.delete(request);
  }
}

const savedCopy = (key) => caches.match(key, { cacheName: SHELL, ignoreVary: true }).catch(() => undefined);

/** The server's page if it answers in time, otherwise the saved one. */
async function page(network) {
  const saved = await savedCopy("/");
  if (!saved) return network;
  return Promise.race([
    network.then((r) => (r.status >= 500 ? saved : r), () => saved),
    new Promise((resolve) => setTimeout(resolve, WAIT_MS, saved)),
  ]);
}

self.addEventListener("install", (event) => {
  self.skipWaiting();
  event.waitUntil(fetch("/", { cache: "no-store" }).then(saveShell));
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches.keys().then((names) =>
      Promise.all(names.filter((n) => n.startsWith("iron-shell-") && n !== SHELL).map((n) => caches.delete(n))),
    ),
  );
});

self.addEventListener("fetch", (event) => {
  const { request } = event;
  const url = new URL(request.url);
  if (request.method !== "GET" || url.origin !== self.location.origin) return;

  if (request.mode === "navigate" && url.pathname === "/") {
    const network = fetch(request);
    event.waitUntil(
      network.then((r) => saveShell(r.clone())).catch((e) => console.warn("Page shell not saved:", e)),
    );
    event.respondWith(page(network));
  } else if (url.pathname === "/") {
    // LazyBoundary asks for the page before it reloads for a missing chunk. Saving that
    // answer first means the reload cannot be given the old page again.
    event.respondWith(fetch(request).then(async (r) => {
      await saveShell(r.clone()).catch((e) => console.warn("Page shell not saved:", e));
      return r;
    }));
  } else if (url.pathname === "/theme.js" || url.pathname.startsWith("/assets/")) {
    event.respondWith(savedCopy(request).then((saved) => saved ?? fetch(request)));
  }
});
