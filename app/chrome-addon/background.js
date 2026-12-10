// SmartTube links: YouTube links that come into Chrome from somewhere else (Discord, email, another site) play in the
// SmartTube app instead. Browsing YouTube itself in Chrome is left alone.
// The link goes to SmartTube through Chrome's native messaging (no "Open this app?" prompt); the tab is then closed.

const HOST = "app.smarttube.links";

// A link to something SmartTube can show: a video, Short, live stream, playlist or channel
const SHOWABLE = /^https?:\/\/(?:(?:www|m|music)\.)?(?:youtube\.com\/(?:watch\?|shorts\/|live\/|embed\/|playlist\?|@|channel\/|c\/|user\/)|youtu\.be\/[\w-]{11})/i;
const isYouTube = (url) => {
  try { const h = new URL(url).hostname; return /(^|\.)youtube\.com$/i.test(h) || /^(www\.)?youtu\.be$/i.test(h); }
  catch { return false; }
};
// A tab with nothing in it yet (new tab, blank page)
const isBlank = (url) => !url || url === "about:blank" || url.startsWith("chrome://newtab") || url.startsWith("chrome://new-tab-page");

async function enabled() {
  const { off } = await chrome.storage.local.get("off");
  return !off;
}

// The last page each tab showed (kept in session storage: the service worker may be stopped between events)
async function lastUrl(tabId) {
  const key = "t" + tabId;
  return (await chrome.storage.session.get(key))[key];
}

chrome.webNavigation.onCommitted.addListener(({ tabId, frameId, url }) => {
  if (frameId === 0) chrome.storage.session.set({ ["t" + tabId]: url });
});
chrome.tabs.onRemoved.addListener((tabId) => chrome.storage.session.remove("t" + tabId));

chrome.webNavigation.onBeforeNavigate.addListener(async ({ tabId, frameId, url }) => {
  if (frameId !== 0 || !SHOWABLE.test(url) || !(await enabled())) return;
  const prev = await lastUrl(tabId);
  if (prev && isYouTube(prev)) return; // already on YouTube in this tab: the user is browsing it here
  if (isBlank(prev)) {
    // A new tab: leave it if it was opened from a YouTube page (e.g. a video opened in a new tab)
    const tab = await chrome.tabs.get(tabId).catch(() => null);
    if (tab?.openerTabId != null) {
      const opener = (await lastUrl(tab.openerTabId)) ?? (await chrome.tabs.get(tab.openerTabId).catch(() => null))?.url;
      if (opener && isYouTube(opener)) return;
    }
  }
  chrome.runtime.sendNativeMessage(HOST, { url }, (reply) => {
    if (chrome.runtime.lastError || !reply?.ok) {
      // SmartTube isn't installed (or couldn't take it): the video plays here in Chrome as usual
      console.warn("SmartTube links:", chrome.runtime.lastError?.message ?? reply);
      return;
    }
    if (isBlank(prev)) chrome.tabs.remove(tabId).catch(() => {});
    else chrome.tabs.goBack(tabId).catch(() => {}); // back to the page the link was on
  });
});

// The toolbar button turns it off and on
async function showState() {
  const on = await enabled();
  const s = on ? "" : "-off";
  chrome.action.setIcon({ path: { 16: `icon16${s}.png`, 48: `icon48${s}.png`, 128: `icon128${s}.png` } });
  chrome.action.setTitle({ title: on ? "SmartTube links: on (click to turn off)" : "SmartTube links: off (click to turn on)" });
}
chrome.action.onClicked.addListener(async () => {
  await chrome.storage.local.set({ off: await enabled() });
  showState();
});
chrome.runtime.onStartup.addListener(showState);
chrome.runtime.onInstalled.addListener(showState);
