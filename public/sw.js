// The staff web app used to install a service worker here that cached its
// pages for offline use. The staff app is now Android-only, so this
// replacement removes itself and its caches from any browser that still has
// the old one, and the customer pages load fresh from the network.
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (event) => {
  event.waitUntil(
    (async () => {
      for (const key of await caches.keys()) await caches.delete(key);
      await self.registration.unregister();
      for (const client of await self.clients.matchAll({ type: "window" })) {
        client.navigate(client.url);
      }
    })(),
  );
});
