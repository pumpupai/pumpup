// Web push from FCM; the fetch listener keeps Chrome's installability criteria.
self.addEventListener("fetch", () => {});
// Take over from an older worker at once, not when every Pump Up window has closed.
self.addEventListener("install", () => self.skipWaiting());

// An FCM message: { notification: { title, body }, data: { path, … } }.
self.addEventListener("push", (e) => e.waitUntil(doShow(e.data.json())));

/// Shows the push unless a Pump Up window has focus — a covered PWA window still reads as visible.
async function doShow(m) {
  const windows = await clients.matchAll({ type: "window", includeUncontrolled: true });
  if (!windows.some((w) => w.focused)) {
    const options = { body: m.notification.body, icon: "/icon-192.png", data: { path: m.data.path } };
    await self.registration.showNotification(m.notification.title, options);
  }
}

self.addEventListener("notificationclick", (e) => {
  e.notification.close();
  e.waitUntil(doOpen(e.notification.data.path));
});

/// Focuses an open Pump Up window and posts it the path (`doListenPushClicks`), else opens a new one there.
async function doOpen(path) {
  const [w] = await clients.matchAll({ type: "window", includeUncontrolled: true });
  if (w) {
    await w.focus();
    w.postMessage({ path });
  } else {
    await clients.openWindow(path);
  }
}
