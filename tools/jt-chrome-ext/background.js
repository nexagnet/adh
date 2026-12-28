// Bấm biểu tượng extension thì mở (hoặc đưa lên trước) tab bảng điều khiển.
// Lịch hằng ngày: đến giờ đã hẹn thì mở một tab bảng điều khiển ở chế độ tự động (?auto=1); việc đồng bộ do bảng điều khiển làm.
// Chrome phải đang mở vào giờ đó (nếu đang đóng thì chạy khi mở lại Chrome).
import { retryTabsBusy } from './lib/util.js';

const PANEL = () => chrome.runtime.getURL('panel.html');
const ALARM = 'adh-daily-sync';

chrome.action.onClicked.addListener(async () => {
  const [existing] = await chrome.tabs.query({ url: PANEL() });
  if (existing) {
    await retryTabsBusy(() => chrome.tabs.update(existing.id, { active: true }));
    await chrome.windows.update(existing.windowId, { focused: true });
  } else {
    await retryTabsBusy(() => chrome.tabs.create({ url: PANEL() }));
  }
});

chrome.alarms.onAlarm.addListener(async (alarm) => {
  if (alarm.name !== ALARM) return;
  const { dailyEnabled } = await chrome.storage.local.get('dailyEnabled');
  if (!dailyEnabled) return;
  await retryTabsBusy(() => chrome.tabs.create({ url: `${PANEL()}?auto=1`, active: false }));
});
