import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import vm from "node:vm";

const ORIGIN = "https://app.test";
const read = (name) => readFileSync(new URL(name, import.meta.url), "utf8");
const pathOf = (key) => new URL(typeof key === "string" ? key : key.url, ORIGIN).pathname;
const shell = (build) => `<script src="/theme.js"></script><script src="/assets/${build}.js"></script>`;

/** A browser with a server behind it: `server` maps paths to bodies, `up` is false while it is unreachable. */
function browser() {
  const b = { server: {}, up: true, delayMs: 0, stores: new Map(), requests: [], unregistered: false, timers: [] };
  const respond = async (path) => {
    b.requests.push(path);
    if (b.delayMs) await new Promise((r) => b.timers.push(r));
    if (!b.up) throw new TypeError("Failed to fetch");
    const body = b.server[path];
    if (typeof body === "number") return new Response("error", { status: body, headers: { "content-type": "text/html" } });
    if (body === undefined) return new Response("missing", { status: 404 });
    return new Response(body, { headers: { "content-type": path === "/" ? "text/html; charset=utf-8" : "text/javascript" } });
  };
  const fetch = (key) => respond(pathOf(key));
  const cache = (entries) => {
    const c = {
      match: async (key) => entries.get(pathOf(key))?.clone(),
      put: async (key, response) => void entries.set(pathOf(key), response),
      add: (key) => c.addAll([key]),
      addAll: async (keys) => {
        const got = await Promise.all(keys.map(fetch));
        if (got.some((r) => !r.ok)) throw new TypeError("Request failed");
        keys.forEach((k, i) => entries.set(pathOf(k), got[i]));
      },
      keys: async () => [...entries.keys()].map((p) => ({ url: ORIGIN + p })),
      delete: async (key) => entries.delete(pathOf(key)),
    };
    return c;
  };
  const caches = {
    open: async (name) => cache(b.stores.get(name) ?? b.stores.set(name, new Map()).get(name)),
    keys: async () => [...b.stores.keys()],
    delete: async (name) => b.stores.delete(name),
    match: async (key, { cacheName }) => (b.stores.has(cacheName) ? cache(b.stores.get(cacheName)).match(key) : undefined),
  };
  b.start = (file) => {
    const on = {};
    const self = {
      location: { origin: ORIGIN }, skipWaiting() {},
      addEventListener: (name, fn) => { on[name] = fn; },
      registration: { unregister: async () => { b.unregistered = true; } },
    };
    vm.runInNewContext(read(file), {
      self, caches, fetch, URL, Set, Promise, console: { warn() {} },
      setTimeout: (fn, _ms, arg) => setImmediate(fn, arg),
    });
    const run = async (name, extra = {}) => {
      const waits = [];
      let answer;
      on[name]?.({ ...extra, waitUntil: (p) => waits.push(p), respondWith: (p) => { answer = p; } });
      return { answer, done: () => Promise.all(waits) };
    };
    b.install = async () => { await (await run("install")).done(); await (await run("activate")).done(); };
    b.request = (path, mode = "navigate", method = "GET") =>
      run("fetch", { request: { url: new URL(path, ORIGIN).href, mode, method } });
    b.open = async () => {
      const { answer, done } = await b.request("/");
      const text = await (await answer).text();
      b.delayMs = 0;
      b.timers.splice(0).forEach((go) => go());
      await done();
      return text;
    };
  };
  b.deploy = (build) => { b.server = { "/": shell(build), "/theme.js": "theme", [`/assets/${build}.js`]: build }; };
  return b;
}

async function installed() {
  const b = browser();
  b.deploy("one");
  b.start("../public/sw.js");
  await b.install();
  return b;
}

test("an unreachable server still gives a page and its script", async () => {
  const b = await installed();
  b.up = false;
  assert.equal(await b.open(), shell("one"));
  assert.equal(await (await (await b.request("/assets/one.js", "cors")).answer).text(), "one");
});

test("a slow server gives the saved page", async () => {
  const b = await installed();
  b.deploy("two");
  b.delayMs = 2700;
  assert.equal(await b.open(), shell("one"));
});

test("a server error gives the saved page and does not replace it", async () => {
  const b = await installed();
  b.server["/"] = 503;
  assert.equal(await b.open(), shell("one"));
  b.up = false;
  assert.equal(await b.open(), shell("one"));
});

test("a new build is shown at once when the server answers, and saved", async () => {
  const b = await installed();
  b.deploy("two");
  assert.equal(await b.open(), shell("two"));
  b.up = false;
  assert.equal(await b.open(), shell("two"));
  assert.equal(await (await (await b.request("/assets/two.js", "cors")).answer).text(), "two");
});

test("asking for the page before a reload saves the new build", async () => {
  const b = await installed();
  b.deploy("two");
  assert.equal(await (await (await b.request("/", "cors")).answer).text(), shell("two"));
  b.up = false;
  assert.equal(await b.open(), shell("two"));
});

test("a build with a missing file does not replace the saved page", async () => {
  const b = await installed();
  b.deploy("two");
  delete b.server["/assets/two.js"];
  await b.open();
  b.up = false;
  assert.equal(await b.open(), shell("one"));
});

test("a page that is not the app is not saved", async () => {
  const b = await installed();
  b.server["/"] = "<h1>Checking your browser</h1>";
  await b.open();
  b.up = false;
  assert.equal(await b.open(), shell("one"));
});

test("files from builds before the previous one are deleted", async () => {
  const b = await installed();
  for (const build of ["two", "three"]) {
    b.deploy(build);
    await b.open();
  }
  assert.deepEqual([...b.stores.get("iron-shell-v1").keys()].sort(),
    ["/", "/assets/three.js", "/assets/two.js", "/theme.js"]);
});

test("a changed theme script is picked up without a new build", async () => {
  const b = await installed();
  b.server["/theme.js"] = "theme 2";
  await b.open();
  assert.equal(await (await (await b.request("/theme.js", "no-cors")).answer).text(), "theme 2");
});

test("other requests are left to the browser", async () => {
  const b = await installed();
  for (const [path, mode, method] of [["/api/status", "cors"], ["/admin", "navigate"], ["/privacy.html", "navigate"],
    ["/", "navigate", "POST"], ["https://appleid.cdn-apple.com/assets/a.js", "no-cors"]]) {
    assert.equal((await b.request(path, mode, method)).answer, undefined, path);
  }
});

test("the off switch deletes the saved page and removes the worker", async () => {
  const b = await installed();
  b.stores.set("someone-else", new Map());
  b.start("../sw-off.js");
  await b.install();
  assert.deepEqual([...b.stores.keys()], ["someone-else"]);
  assert.equal(b.unregistered, true);
  assert.equal((await b.request("/")).answer, undefined);
});
