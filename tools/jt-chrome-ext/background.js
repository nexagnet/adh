// Bấm biểu tượng extension thì mở (hoặc đưa lên trước) tab bảng điều khiển.
// Không chạy nền, không hẹn giờ: mọi việc chỉ xảy ra khi bạn mở bảng điều khiển và bấm nút.
chrome.action.onClicked.addListener(async () => {
  const url = chrome.runtime.getURL('panel.html');
  const [existing] = await chrome.tabs.query({ url });
  if (existing) {
    await chrome.tabs.update(existing.id, { active: true });
    await chrome.windows.update(existing.windowId, { focused: true });
  } else {
    await chrome.tabs.create({ url });
  }
});
