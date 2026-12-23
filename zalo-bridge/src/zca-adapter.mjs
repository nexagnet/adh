// Bộ điều hợp THẬT dùng thư viện không chính thức zca-js (ghim đúng 2.3.0 trong package.json và package-lock.json).
// Thư viện giả lập Zalo Web nên trái điều khoản Zalo và tài khoản phụ có thể bị khóa; xem docs/ADR-0002.
// Cố ý KHÔNG dùng: bất kỳ hàm gửi hay dò hàng loạt nào khác ngoài những hàm liệt kê dưới đây.
// Từ 23/12/2026 (chủ dự án yêu cầu) có thêm việc CHỈ ĐỌC đồng bộ tin riêng cũ từ điện thoại, tắt mặc định, người giữ điện thoại phải bấm đồng ý (xem phone-sync.mjs).
// Từ 25/11/2026 (chủ shop duyệt) có thêm đúng MỘT hàm nhận lời mời kết bạn: acceptFriendRequest, chỉ cho người đã nhận Tin 1 từ chính bộ nối và vừa tự gửi lời mời tới (xem Bridge.acceptFriendRequest).
// Từ 24/11/2026 (chủ shop duyệt) có thêm đúng MỘT hàm thả tim vào tin khách vừa nhắn: addReaction (xem Bridge.react).
// Từ 24/11/2026 (chủ shop duyệt) có thêm đúng MỘT hàm CHỈ ĐỌC: getAllFriends, chỉ để đối chiếu người đã nhận Tin 1 (xem Bridge.checkFriends); danh sách không rời bộ nối.
// Từ 23/12/2026 (chủ dự án duyệt) cũng lần đọc đó lấy thêm TÊN hiển thị, chỉ trả tên của người Adh hỏi (khách đã nhận Tin 1); không số điện thoại, không ảnh.
// Từ 23/11/2026 (chủ shop chốt: tài khoản phụ chủ động kết bạn) có thêm đúng MỘT hàm: sendFriendRequest, chỉ cho người đã nhận Tin 1.
// Từ 25/11/2026 (chủ shop duyệt) có thêm đúng MỘT hàm thu hồi lời mời kết bạn đã gửi mà chưa ai đồng ý: undoFriendRequest (xem Bridge.undoFriendRequest).
// Từ D19 (23/11/2026, chủ shop chốt) có thêm đúng ba hàm để tạo nhóm theo khu vực: createGroup, enableGroupLink, addGroupDeputy.
// Từ D18 (23/11/2026, chủ shop chốt) có thêm đúng hai hàm để nhắn khách đã mua của chính họ, mỗi người một tin: findUser (một số)
// và sendMessage (văn bản, một người). Có trần ngày, khoảng nghỉ cố định, khung giờ và cầu dao ở bridge.mjs; không che việc dùng thư viện.
// Không đặt userAgent, không đổi dấu vân tay, không proxy: dùng mặc định của thư viện, không thêm lớp nào để che.

import { openChannel } from './phone-sync.mjs';
import { Zalo, AvatarSize, FriendEventType, LoginQRCallbackEventType, Reactions, ThreadType } from 'zca-js';

const validZaloId = (id) => typeof id === 'string' && /^\d{1,32}$/.test(id);

function deputyRole(group, uid) {
  if (group.creatorId === uid || group.adminIds.includes(uid)) return 'ADMIN';
  const lists = [group.memberIds, Array.isArray(group.currentMems) ? group.currentMems.map((member) => member?.id) : null];
  if (lists.some((ids) => Array.isArray(ids) && ids.includes(uid))) return 'MEMBER';
  const pending = group.pendingApprove?.uids;
  if (Array.isArray(pending) && pending.includes(uid)) return 'UNKNOWN';
  // Zalo có thể chỉ trả về một phần danh sách; thiếu UID tự nó không phải bằng chứng vắng mặt.
  const complete = group.hasMoreMember === 0 && Number.isSafeInteger(group.totalMember) && group.totalMember > 0
    && lists.some((ids) => Array.isArray(ids) && ids.length === group.totalMember
      && ids.every(validZaloId) && new Set(ids).size === ids.length
      && ids.includes(group.creatorId) && group.adminIds.every((id) => ids.includes(id)));
  return complete ? 'ABSENT' : 'UNKNOWN';
}

/** Chỉ các con số đếm (không có mã Zalo của ai) để biết vì sao chưa đọc rõ được vai trò của một người trong nhóm. */
function deputyDiag(group, uid) {
  const count = (list) => (Array.isArray(list) ? list.length : null);
  const pending = group.pendingApprove?.uids;
  const diag = {
    hasMore: Number.isSafeInteger(group.hasMoreMember) ? group.hasMoreMember : null,
    total: Number.isSafeInteger(group.totalMember) ? group.totalMember : null,
    memberIds: count(group.memberIds),
    currentMems: count(group.currentMems),
    pending: count(pending),
    pendingTarget: Array.isArray(pending) && pending.includes(uid),
  };
  return diag;
}

// Tin không phải chữ của khách: chỉ nhận các loại dưới đây (tin hệ thống của Zalo như thiệp, thông báo không nằm trong danh sách).
const MEDIA_KIND_BY_TYPE = Object.freeze({
  'chat.photo': 'ANH',
  'chat.doodle': 'ANH',
  'chat.gif': 'ANH',
  'chat.sticker': 'NHAN_DAN',
  'chat.voice': 'GHI_AM',
  'chat.video.msg': 'VIDEO',
  'share.file': 'TEP',
  'chat.location.new': 'KHAC',
  'chat.link': 'KHAC',
  'chat.recommended': 'KHAC', // liên kết, danh thiếp; cuộc gọi nhỡ có thể cũng đi loại này (chưa kiểm chứng)
});

export class ZcaAdapter {
  constructor() {
    // checkUpdate: false để không gọi ra ngoài chỉ để kiểm phiên bản gói; logging: false để thư viện không in dữ liệu.
    this.zalo = new Zalo({ selfListen: false, checkUpdate: false, logging: false });
    this.api = null;
    this.pending = null;
  }

  async restore(creds) {
    this.stopListening();
    this.api = await this.zalo.login({ imei: creds.imei, cookie: creds.cookie, userAgent: creds.userAgent });
    return { ownId: String(this.api.getOwnId()) };
  }

  listen(h) {
    const listener = this.api.listener;
    listener.on('connected', () => h.onConnected());
    listener.on('friend_event', (ev) => {
      // Chỉ loại ADD (đã thành bạn) do người khác thực hiện. REQUEST (người khác tự gửi lời mời) không chuyển đi.
      if (ev.isSelf) return;
      if (ev.type === FriendEventType.REQUEST) {
        // Người khác gửi lời mời cho tài khoản phụ: chỉ chuyển MÃ người gửi (không chuyển lời nhắn kèm theo); bộ nối tự bỏ người không thuộc hệ thống.
        if (h.onFriendRequest) h.onFriendRequest(String(ev.data?.fromUid ?? ev.threadId));
        return;
      }
      if (ev.type !== FriendEventType.ADD) return;
      const uid = typeof ev.data === 'string' ? ev.data : ev.threadId;
      h.onFriendAdd(String(uid));
    });
    // Tin do chính tài khoản này gửi (kể cả gõ trên điện thoại): chỉ nghe khi có nơi nhận là hộp thư chung (23/12/2026, chủ dự án duyệt).
    listener.selfListen = Boolean(h.onMessage && h.onSelfMessage);
    if (h.onMessage) {
      // Chỉ tin nhắn RIÊNG (1-1) của người khác. Không đọc tin nhóm, không đọc lịch sử cũ. Tin không phải chữ chỉ báo LOẠI:
      // không đọc, không chuyển, không tải nội dung, đường dẫn hay tệp.
      listener.on('message', (m) => {
        if (m.type !== ThreadType.User || m.isSelf) {
          if (!m.isSelf) h.onSignal?.('nhom');
          else if (m.type === ThreadType.User && typeof m.data?.content === 'string') h.onSelfMessage?.(String(m.threadId), m.data.content, m.data.msgId);
          return;
        }
        if (typeof m.data?.content !== 'string') {
          const type = m.data?.msgType;
          h.onNonText?.(String(m.threadId), Object.hasOwn(MEDIA_KIND_BY_TYPE, type) ? MEDIA_KIND_BY_TYPE[type] : null, m.data?.dName);
          return;
        }
        h.onMessage(String(m.threadId), m.data.content, { msgId: m.data.msgId, cliMsgId: m.data.cliMsgId }, m.data.dName);
      });
    }
    // Chỉ để biết đường nghe còn nhận được gói tin: đếm, không đọc nội dung.
    for (const ev of ['typing', 'seen_messages', 'delivered_messages']) listener.on(ev, () => h.onSignal?.('tin_hieu'));
    listener.on('disconnected', (code) => h.onDisconnected(code));
    listener.on('error', () => h.onSignal?.('loi')); // nội dung lỗi socket có thể chứa dữ liệu: chỉ đếm; đứt thật sẽ có 'disconnected'
    listener.start({ retryOnClose: false }); // nối lại do lõi cầu nối làm, có backoff và giới hạn
  }

  stopListening() {
    try {
      this.api?.listener.removeAllListeners();
      this.api?.listener.stop();
    } catch {
      // đã đóng rồi
    }
  }

  async getPhone(uid) {
    const r = await this.api.getUserInfo(uid);
    const profiles = Object.values(r?.changed_profiles ?? {});
    const p = profiles.find((x) => String(x?.userId) === String(uid)) ?? profiles[0];
    return p?.phoneNumber || null;
  }

  /** Tìm mã Zalo và tên hiển thị của MỘT số điện thoại khách đã mua (để gửi tin mời). Không liệt kê, không dò hàng loạt. */
  async findPerson(phone) {
    const u = await this.findOne(phone, AvatarSize.Large);
    return u?.uid ? { uid: String(u.uid), name: u.zalo_name || u.display_name || null } : null;
  }

  /** Chỗ DUY NHẤT gọi findUser của thư viện (test no-send khóa số chỗ gọi). */
  async findOne(phone, avatarSize) {
    return this.api.findUser(phone, avatarSize);
  }

  /**
   * Tra MỘT số điện thoại: mã Zalo, tên hiển thị và đường dẫn ảnh đại diện (cỡ nhỏ). Chỉ để chủ shop xác nhận đúng mẹ trước khi làm phó
   * nhóm. Không liệt kê, không dò hàng loạt, không nhắn, không kết bạn.
   */
  async findProfile(phone) {
    const u = await this.findOne(phone, AvatarSize.Small);
    if (!u?.uid) return null;
    return { uid: String(u.uid), name: String(u.zalo_name || u.display_name || ''), avatarUrl: typeof u.avatar === 'string' ? u.avatar : null };
  }

  /**
   * Tải ảnh đại diện (nhỏ) thành data URI để trang quản trị hiện được mà không phải mở thêm nguồn ảnh ngoài. Chỉ https tới máy chủ ảnh của
   * Zalo, không theo chuyển hướng, giới hạn dung lượng và loại tệp. Lỗi thì trả null (chỉ mất ảnh).
   */
  async fetchAvatar(url) {
    let u;
    try {
      u = new URL(String(url));
    } catch {
      return null;
    }
    if (u.protocol !== 'https:' || u.port !== '' || !/(^|\.)(zadn\.vn|zdn\.vn|zalo\.me|zaloapp\.com)$/.test(u.hostname)) return null;
    const r = await fetch(u, { redirect: 'error', signal: AbortSignal.timeout(6000) });
    if (!r.ok) return null;
    const type = (r.headers.get('content-type') ?? '').split(';')[0].trim();
    if (!/^image\/(jpeg|png|webp)$/.test(type)) return null;
    const buf = Buffer.from(await r.arrayBuffer());
    if (buf.length === 0 || buf.length > 100 * 1024) return null;
    return `data:${type};base64,${buf.toString('base64')}`;
  }

  /**
   * Gửi MỘT tin văn bản cho MỘT người, hoặc (group = true) vào MỘT nhóm vừa tự tạo (tin chào đầu nhóm). Không đính kèm, không gửi lời mời
   * kết bạn. Chỗ DUY NHẤT gọi sendMessage.
   */
  async sendText(id, text, group = false) {
    return this.api.sendMessage({ msg: text }, id, group ? ThreadType.Group : ThreadType.User);
  }

  /** Thả MỘT tim vào MỘT tin riêng của khách (đúng tin cầu nối vừa nhận). Chỗ DUY NHẤT gọi addReaction; không gửi chữ. */
  async addHeart(uid, msgId, cliMsgId) {
    return this.api.addReaction(Reactions.HEART, { data: { msgId: String(msgId), cliMsgId: String(cliMsgId) }, threadId: String(uid), type: ThreadType.User });
  }

  /** Gửi MỘT lời mời kết bạn (kèm câu ngắn) cho MỘT người đã nhận Tin 1. Chỗ DUY NHẤT gọi sendFriendRequest. Thành công trả chuỗi rỗng. */
  async sendFriendRequest(uid, text) {
    return this.api.sendFriendRequest(text, uid);
  }

  /** Nhận MỘT lời mời kết bạn đã tới (25/11/2026, chủ shop duyệt). Chỗ DUY NHẤT gọi acceptFriendRequest. Thành công trả chuỗi rỗng. */
  async acceptFriendRequest(uid) {
    return this.api.acceptFriendRequest(uid);
  }

  /** Thu hồi MỘT lời mời kết bạn đã gửi cho MỘT người (25/11/2026, chủ shop duyệt). Chỗ DUY NHẤT gọi undoFriendRequest. Thành công trả chuỗi rỗng. */
  async undoFriendRequest(uid) {
    return this.api.undoFriendRequest(uid);
  }

  async addUserToGroup(uid, groupId) {
    return this.api.addUserToGroup(uid, groupId);
  }

  /** Tạo MỘT nhóm với vài người đã đồng ý vào nhóm (D19). Không ảnh đại diện, không gì khác. */
  async createGroup(name, members) {
    return this.api.createGroup({ name, members });
  }

  /** Bật link mời của nhóm vừa tạo (để khách tự bấm khi việc thêm trực tiếp lỗi). */
  async enableGroupLink(groupId) {
    return this.api.enableGroupLink(groupId);
  }

  /** Thêm MỘT phó nhóm (mẹ) vào nhóm vừa tạo. */
  async addGroupDeputy(uid, groupId) {
    return this.api.addGroupDeputy(uid, groupId);
  }

  /**
   * Chỉ ĐỌC: nhóm mà tài khoản phụ đang tham gia (mã, tên, số thành viên, cài đặt "chỉ quản trị viên được thêm", tài khoản phụ có
   * phải quản trị viên không). Để chủ shop chọn đúng "mã nhóm Zalo" cho Adh. Không liệt kê bạn bè, không dò ai.
   */
  /** Chỉ đọc một nhóm thuộc phiên hiện tại. Không chuyển thông tin thành viên ra khỏi bộ nối. */
  async resolveGroupInviteLink(link) {
    const data = await this.api.getGroupLinkInfo({ link });
    const id = String(data?.groupId ?? '');
    return /^\d{1,32}$/.test(id) ? id : null;
  }

  async hasGroupMembership(groupId) {
    const membership = (await this.api.getAllGroups())?.gridVerMap;
    return !membership || typeof membership !== 'object' || Array.isArray(membership)
      ? null : Object.hasOwn(membership, groupId);
  }

  async joinGroupLink(link) {
    return this.api.joinGroupLink(link);
  }

  async inspectGroup(groupId, deputyUid = null) {
    const api = this.api;
    const membership = (await api.getAllGroups())?.gridVerMap;
    if (!membership || typeof membership !== 'object' || Array.isArray(membership)) return null;
    if (!Object.hasOwn(membership, groupId)) return { present: false };

    const group = (await api.getGroupInfo(groupId))?.gridInfoMap?.[groupId];
    const adminOnlyAdd = group?.setting?.addMemberOnly;
    if (String(group?.groupId) !== groupId || ![0, 1].includes(adminOnlyAdd)
      || typeof group.creatorId !== 'string' || !Array.isArray(group.adminIds)) return null;
    const own = String(api.getOwnId());
    const owner = group.creatorId === own;
    const admin = owner || group.adminIds.includes(own);
    const evidence = { present: true, adminOnlyAdd: adminOnlyAdd === 1, admin, inviteLink: null };
    if (deputyUid !== null) {
      if (!validZaloId(group.groupId) || !validZaloId(own) || !validZaloId(group.creatorId)
        || !group.adminIds.every(validZaloId)) return null;
      const role = deputyRole(group, deputyUid);
      return { ...evidence, groupId, owner, deputyRole: role, ...(role === 'UNKNOWN' ? { deputyDiag: deputyDiag(group, deputyUid) } : {}) };
    }
    if (evidence.adminOnlyAdd && !admin) return evidence;

    try {
      const detail = await api.getGroupLinkDetail(groupId);
      return { ...evidence, inviteLink: detail?.enabled === 1 ? detail.link : null };
    } catch {
      // Đọc được vai trò, nhưng chưa đủ bằng chứng để cấp quyền dùng chung.
      return evidence;
    }
  }
  async listGroups() {
    const own = String(this.api.getOwnId());
    const all = await this.api.getAllGroups();
    const ids = Object.keys(all?.gridVerMap ?? {}).filter((id) => /^\d{1,32}$/.test(id)).slice(0, 300);
    const out = [];
    for (let i = 0; i < ids.length; i += 20) {
      const r = await this.api.getGroupInfo(ids.slice(i, i + 20));
      for (const [id, g] of Object.entries(r?.gridInfoMap ?? {})) {
        out.push({
          id: String(id),
          name: String(g?.name ?? '').slice(0, 120),
          members: Number(g?.totalMember ?? 0) || 0,
          adminOnlyAdd: Number(g?.setting?.addMemberOnly ?? 0) === 1,
          isAdmin: String(g?.creatorId) === own || (g?.adminIds ?? []).map(String).includes(own),
        });
      }
    }
    return out;
  }

  /**
   * CHỈ ĐỌC: xin MỘT trang tin cũ của các cuộc trò chuyện riêng qua kết nối nghe đang sống (sự kiện old_messages), không đăng nhập thêm,
   * không gửi tin. Chỉ trả về giờ, mã tin, cờ "tin do chính tài khoản này gửi" và cờ "thuộc đúng cuộc trò chuyện đang hỏi" (askedUid); KHÔNG trả
   * nội dung hay mã người, nên không ai ngoài hệ thống bị lộ.
   */
  async oldMessagesPage(lastMsgId, timeoutMs, askedUid = null) {
    const listener = this.api.listener;
    return new Promise((resolve, reject) => {
      let done = false;
      const finish = (fn, value) => {
        if (done) return;
        done = true;
        clearTimeout(timer);
        listener.off('old_messages', onOld);
        fn(value);
      };
      const onOld = (messages, type) => {
        if (type !== ThreadType.User || !Array.isArray(messages)) return;
        finish(resolve, messages.map((m) => ({ ts: Number(m?.data?.ts), msgId: String(m?.data?.msgId ?? ''), self: m?.isSelf === true, inThread: askedUid !== null && String(m?.threadId) === askedUid })));
      };
      const timer = setTimeout(() => finish(reject, Object.assign(new Error('quá thời gian'), { name: 'TimeoutError' })), timeoutMs);
      listener.on('old_messages', onOld);
      try {
        listener.requestOldMessages(ThreadType.User, lastMsgId);
      } catch (e) {
        finish(reject, e);
      }
    });
  }

  /**
   * CHỈ ĐỌC: kênh đồng bộ tin cũ trên kết nối nghe đang sống, và cách đổi mã toàn cục của điện thoại sang mã Zalo (100 mã mỗi lần, như Zalo Web).
   * Không trả tên, số điện thoại hay ảnh.
   */
  openPhoneSync() {
    const api = this.api;
    if (typeof api.adhGlobalIds !== 'function') {
      api.custom('adhGlobalIds', async ({ utils, props }) => {
        const params = utils.encodeAES(JSON.stringify({ globalUids: JSON.stringify(props) }));
        return utils.resolve(await utils.request(utils.makeURL(`${api.zpwServiceMap.profile[0]}/api/gid/decrypt`, { params }), { method: 'GET' }));
      });
    }
    const toUids = async (ids) => {
      const out = new Map();
      for (let i = 0; i < ids.length; i += 100) {
        const r = await api.adhGlobalIds(ids.slice(i, i + 100));
        for (const [gid, uid] of Object.entries(r?.data ?? r ?? {})) if (validZaloId(String(uid))) out.set(gid, String(uid));
      }
      return out;
    };
    return { channel: openChannel(api.listener), toUids };
  }

  /** Chỉ ĐỌC: mã Zalo và tên hiển thị của mọi bạn hiện có. Chỉ dùng cho {@code Bridge.checkFriends}, nơi lọc còn đúng người Adh hỏi; không trả số hay ảnh. */
  async friendList() {
    const all = await this.api.getAllFriends();
    return (Array.isArray(all) ? all : []).map((u) => ({ uid: String(u?.userId ?? ''), name: u?.zaloName || u?.displayName || null }))
      .filter((f) => /^\d{1,32}$/.test(f.uid));
  }

  /** Chỉ đọc trạng thái quan hệ của một người. */
  async friendRequestStatus(uid) {
    return this.api.getFriendRequestStatus(uid);
  }

  /** Chỉ đọc. Tên, ảnh và nội dung lời mời không đi qua bộ điều hợp. */
  async hasSentFriendRequest(uid) {
    const requests = await this.api.getSentFriendRequest();
    return requests !== null && typeof requests === 'object' && !Array.isArray(requests)
      && Object.hasOwn(requests, uid) && requests[uid]?.userId === uid;
  }

  loginQR(h) {
    let abortFn = null;
    const promise = (async () => {
      let creds = null;
      const api = await this.zalo.loginQR({}, (ev) => {
        switch (ev.type) {
          case LoginQRCallbackEventType.QRCodeGenerated:
            abortFn = ev.actions.abort;
            h.onQr(ev.data.image);
            break;
          case LoginQRCallbackEventType.QRCodeScanned:
            abortFn = ev.actions.abort;
            h.onScanned();
            break;
          case LoginQRCallbackEventType.QRCodeExpired:
            h.onExpired();
            ev.actions.abort();
            break;
          case LoginQRCallbackEventType.QRCodeDeclined:
            h.onDeclined();
            ev.actions.abort();
            break;
          case LoginQRCallbackEventType.GotLoginInfo:
            creds = { imei: ev.data.imei, cookie: ev.data.cookie, userAgent: ev.data.userAgent };
            break;
          default:
        }
      });
      if (!creds) throw new Error('không nhận được thông tin đăng nhập');
      // Chưa nhận làm phiên chính: lõi cầu nối kiểm đúng tài khoản phụ rồi mới adoptLogin(); sai thì discardLogin().
      this.pending = api;
      return { creds, ownId: String(api.getOwnId()) };
    })();
    return { promise, abort: () => abortFn?.() };
  }

  /** Nhận phiên vừa quét QR làm phiên chính, đóng kết nối nghe cũ (nếu có) để không bị Zalo đá vì trùng kết nối. */
  adoptLogin() {
    this.stopListening();
    this.api = this.pending;
    this.pending = null;
  }

  /** Bỏ phiên vừa quét (sai tài khoản): chỉ đăng xuất phiên đó, KHÔNG đụng phiên chính đang chạy. */
  async discardLogin() {
    const p = this.pending;
    this.pending = null;
    await p?.logout();
  }

  async logout() {
    await this.api?.logout();
    this.api = null;
  }
}
