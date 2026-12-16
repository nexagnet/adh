// Logic chờ OTP (thuần, không dùng API Chrome nên test được). panel.js nối vào tab J&T và Gmail thật.
// Bài học 16/12/2026: sau khi điền mã, J&T cần vài giây để chuyển trang. Nếu coi "vẫn còn hộp OTP" là
// "mã bị từ chối" rồi tải lại Gmail liên tục thì sẽ báo lỗi sai dù J&T đã đăng nhập xong.

/** Chờ J&T phản hồi sau khi điền OTP. 'accepted' = đã rời bước OTP; 'rejected' = J&T báo mã sai/hết hạn; 'pending' = chưa thấy gì. */
export async function awaitJtOutcome({ detect, sleep, now, timeoutMs = 30000, intervalMs = 1500 }) {
  const start = now();
  let last = null;
  for (;;) {
    last = await detect();
    if (last.state !== 'otp') return { outcome: 'accepted', state: last.state, waitedMs: now() - start };
    if (last.otpError) return { outcome: 'rejected', state: last.state, waitedMs: now() - start };
    if (now() - start >= timeoutMs) return { outcome: 'pending', state: last.state, waitedMs: now() - start };
    await sleep(intervalMs);
  }
}

/**
 * Chờ thư OTP mới trong Gmail, nhưng KHÔNG mù quáng: giữa các lần tải lại Gmail luôn nhìn tab J&T,
 * J&T đã rời bước OTP thì dừng ngay ({ moved }). Tải lại Gmail thưa (mặc định 10 giây một lần).
 * Trả về { code } | { moved, waitedMs } | { timeout: true, reloads, waitedMs }.
 */
export async function waitForNewOtp({ jtState, reload, readNewCode, sleep, now, cancel = () => {}, timeoutMs = 120000, reloadEveryMs = 10000, listWaitSec = 15, pollMs = 2000 }) {
  const start = now();
  let reloads = 0;
  while (now() - start < timeoutMs) {
    cancel();
    const st = await jtState();
    if (st !== 'otp') return { moved: st, waitedMs: now() - start };
    await reload();
    reloads++;
    // Gmail báo tải xong trước khi vẽ danh sách thư: chờ danh sách hiện, đừng tải lại ngay.
    for (let i = 0; i < listWaitSec; i++) {
      cancel();
      await sleep(1000);
      const r = await readNewCode();
      if (!r?.ready) continue;
      if (r.code) return { code: r.code, reloads, waitedMs: now() - start };
      break;
    }
    const until = now() + reloadEveryMs;
    while (now() < until && now() - start < timeoutMs) {
      cancel();
      await sleep(pollMs);
      const s2 = await jtState();
      if (s2 !== 'otp') return { moved: s2, waitedMs: now() - start };
    }
  }
  return { timeout: true, reloads, waitedMs: now() - start };
}
