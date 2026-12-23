// Lớp bọc thư viện mã hóa đồng bộ tin của chính Zalo (tệp WebAssembly mà Zalo Web tải khi bấm "Đồng bộ tin nhắn").
// Tệp KHÔNG nằm trong repo (repo công khai, tệp là của Zalo): tải bằng src/fetch-zproto.mjs, chỉ nhận đúng bản có mã băm bên dưới.
// Chuyển từ ChatbotX (https://github.com/ChatbotXIO/ChatbotX, integrations/zalo-personal, giấy phép MIT,
// Copyright (c) 2024-present AhaChat LLC), rút gọn. Tên các hàm nhập phải khớp đúng bản WebAssembly này; Zalo đổi bản thì đổi cả hai.

import { createHash, webcrypto } from 'node:crypto';

export const ZPROTO_SHA256 = '398a2016ede72d1e604a6ac13bc7c62f2c44a43f0c1d7b996e968427380fc739';

export function isZproto(bytes) {
  return createHash('sha256').update(bytes).digest('hex') === ZPROTO_SHA256;
}

/** Các giá trị JS mà phía WebAssembly gọi tới bằng số thứ tự. */
class ObjectHeap {
  constructor() {
    this.slots = new Array(128).fill(undefined);
    this.slots.push(undefined, null, true, false);
    this.next = this.slots.length;
  }

  get(i) {
    return this.slots[i];
  }

  add(value) {
    if (this.next === this.slots.length) this.slots.push(this.slots.length + 1);
    const i = this.next;
    this.next = this.slots[i];
    this.slots[i] = value;
    return i;
  }

  take(i) {
    const value = this.slots[i];
    if (i >= 132) {
      this.slots[i] = this.next;
      this.next = i;
    }
    return value;
  }
}

const textDecoder = new TextDecoder('utf-8', { ignoreBOM: true, fatal: true });
const textEncoder = new TextEncoder();
// Thư viện chỉ cần nguồn số ngẫu nhiên cho khóa. Không đưa globalThis thật cho nó.
const SANDBOX_GLOBAL = Object.freeze({ crypto: webcrypto });

class Zproto {
  constructor() {
    this.heap = new ObjectHeap();
    this.wasm = null;
    this.vectorLength = 0;
  }

  async init(bytes) {
    const { instance } = await WebAssembly.instantiate(bytes, { wbg: this.imports() });
    this.wasm = instance.exports;
  }

  bytes() {
    return new Uint8Array(this.wasm.memory.buffer);
  }

  view() {
    return new DataView(this.wasm.memory.buffer);
  }

  readString(ptr, len) {
    const start = ptr >>> 0;
    return textDecoder.decode(this.bytes().subarray(start, start + len));
  }

  passBytes(data) {
    const ptr = this.wasm.__wbindgen_export_2(data.length, 1) >>> 0;
    this.bytes().set(data, ptr);
    this.vectorLength = data.length;
    return ptr;
  }

  passAll(values) {
    return values.flatMap((value) => {
      const ptr = this.passBytes(value);
      return [ptr, this.vectorLength];
    });
  }

  /** Gọi một hàm ghi [giá trị, lỗi, có lỗi] vào chỗ trả về. */
  call(run, read) {
    const ret = this.wasm.__wbindgen_add_to_stack_pointer(-16);
    try {
      run(ret);
      const view = this.view();
      const value = view.getInt32(ret, true);
      const error = view.getInt32(ret + 4, true);
      if (view.getInt32(ret + 8, true)) throw this.heap.take(error);
      return read(value);
    } finally {
      this.wasm.__wbindgen_add_to_stack_pointer(16);
    }
  }

  takeBytes(i) {
    return this.heap.take(i).slice();
  }

  generateKeyPair() {
    return this.call((ret) => this.wasm.zprotoEd25519GenerateKeyPair(ret), (ptr) => {
      const pair = {
        publicKey: this.takeBytes(this.wasm.zprotoed25519keypair_publicKey(ptr)),
        privateKey: this.takeBytes(this.wasm.zprotoed25519keypair_privateKey(ptr)),
      };
      this.wasm.__wbg_zprotoed25519keypair_free(ptr >>> 0, 0);
      return pair;
    });
  }

  decryptMetadata({ ciphertext, identity, ephemeralPrivate }) {
    const args = this.passAll([ciphertext, identity.publicKey, identity.privateKey, ephemeralPrivate]);
    return this.call((ret) => this.wasm.zprotoSync2DecryptMetadata(ret, ...args, 0, 0), (ptr) => {
      const out = {
        plaintext: this.takeBytes(this.wasm.zprotosyncmetadatadecrypted_plaintext(ptr)),
        sessionRecord: this.takeBytes(this.wasm.zprotosyncmetadatadecrypted_sessionRecord(ptr)),
      };
      this.wasm.__wbg_zprotosyncmetadatadecrypted_free(ptr >>> 0, 0);
      return out;
    });
  }

  decryptMessage(ciphertext, sessionRecord) {
    const args = this.passAll([ciphertext, sessionRecord]);
    return this.call((ret) => this.wasm.zprotoSync2DecryptMessage(ret, ...args), (ptr) => {
      const plaintext = this.takeBytes(this.wasm.zprotosyncmessagedecrypted_plaintext(ptr));
      this.wasm.__wbg_zprotosyncmessagedecrypted_free(ptr >>> 0, 0);
      return plaintext;
    });
  }

  /** Phía điện thoại, CHỈ dùng trong test để đóng vai điện thoại. */
  createMetadataCipher({ plaintext, senderIdentity, receiverIdentityPublic, receiverEphemeralPublic }) {
    const args = this.passAll([plaintext, senderIdentity.publicKey, senderIdentity.privateKey, receiverIdentityPublic, receiverEphemeralPublic]);
    return this.call((ret) => this.wasm.zprotoSync2CreateMetadataCipher(ret, ...args, 0, 0), (ptr) => {
      const out = {
        ciphertext: this.takeBytes(this.wasm.zprotosyncmetadatadecrypted_plaintext(ptr)),
        sessionRecord: this.takeBytes(this.wasm.zprotosyncmetadatadecrypted_sessionRecord(ptr)),
      };
      this.wasm.__wbg_zprotosyncmetadataencrypted_free(ptr >>> 0, 0);
      return out;
    });
  }

  encryptMessage(plaintext, sessionRecord) {
    const args = this.passAll([plaintext, sessionRecord]);
    return this.call((ret) => this.wasm.zprotoSync2EncryptMessage(ret, ...args), (ptr) => {
      const out = this.takeBytes(this.wasm.zprotosyncmessagedecrypted_plaintext(ptr));
      this.wasm.__wbg_zprotosyncmessageencrypted_free(ptr >>> 0, 0);
      return out;
    });
  }

  imports() {
    const heap = this.heap;
    const get = (i) => heap.get(i);
    const add = (v) => heap.add(v);
    const guarded = (run) => (...args) => {
      try {
        return run(...args);
      } catch (e) {
        this.wasm.__wbindgen_export_0(add(e));
        return undefined;
      }
    };
    return {
      __wbindgen_object_drop_ref: (i) => {
        heap.take(i);
      },
      __wbindgen_object_clone_ref: (i) => add(get(i)),
      __wbindgen_string_new: (ptr, len) => add(this.readString(ptr, len)),
      __wbindgen_number_new: (v) => add(v),
      __wbindgen_memory: () => add(this.wasm.memory),
      __wbindgen_is_object: (i) => typeof get(i) === 'object' && get(i) !== null,
      __wbindgen_is_string: (i) => typeof get(i) === 'string',
      __wbindgen_is_function: (i) => typeof get(i) === 'function',
      __wbindgen_is_undefined: (i) => get(i) === undefined,
      __wbindgen_throw: (ptr, len) => {
        throw new Error(this.readString(ptr, len));
      },
      __wbg_new_78feb108b6472713: () => add([]),
      __wbg_new_405e22f390576ce2: () => add({}),
      __wbg_new_8a6f238a6ece86ea: () => add(new Error('zproto')),
      __wbg_push_737cfc8c1432c2c6: (arr, v) => get(arr).push(get(v)),
      __wbg_apply_36be6a55257c99bf: guarded((fn, self, args) => add(get(fn).apply(get(self), get(args)))),
      __wbg_call_672a4d21634d4a24: guarded((fn, self) => add(get(fn).call(get(self)))),
      __wbg_call_7cccdd69e0791ae2: guarded((fn, self, arg) => add(get(fn).call(get(self), get(arg)))),
      __wbg_buffer_609cc3eee51ed158: (i) => add(get(i).buffer),
      __wbg_newwithbyteoffsetandlength_d97e637ebe145a9a: (buf, off, len) => add(new Uint8Array(get(buf), off >>> 0, len >>> 0)),
      __wbg_new_a12002a7f91c75be: (i) => add(new Uint8Array(get(i))),
      __wbg_newwithlength_a381634e90c276d4: (len) => add(new Uint8Array(len >>> 0)),
      __wbg_subarray_aa9065fa9dc5df96: (arr, a, b) => add(get(arr).subarray(a >>> 0, b >>> 0)),
      __wbg_set_65595bdd868b3009: (target, source, off) => {
        get(target).set(get(source), off >>> 0);
      },
      __wbg_set_3f1d0b984ed272ed: (target, k, v) => {
        get(target)[heap.take(k)] = heap.take(v);
      },
      __wbg_stack_0ed75d68575b0f3c: (ret, e) => {
        const ptr = this.passBytes(textEncoder.encode(String(get(e).stack ?? '')));
        const view = this.view();
        view.setInt32(ret + 4, this.vectorLength, true);
        view.setInt32(ret, ptr, true);
      },
      __wbg_error_7534b8e9a36f1ab4: (ptr, len) => {
        this.wasm.__wbindgen_export_1(ptr, len, 1);
      },
      // Bản gốc tạo hàm từ chuỗi ("return this"); ở đây không chạy mã từ chuỗi, chỉ trả đối tượng hẹp ở trên.
      __wbg_newnoargs_105ed471475aaf50: () => add(() => SANDBOX_GLOBAL),
      __wbg_static_accessor_GLOBAL_88a902d13a557d07: () => add(SANDBOX_GLOBAL),
      __wbg_static_accessor_GLOBAL_THIS_56578be7e9f832b0: () => add(SANDBOX_GLOBAL),
      __wbg_static_accessor_WINDOW_5de37043a91a9c40: () => 0,
      __wbg_static_accessor_SELF_37c5d418e4bf5819: () => 0,
      __wbg_crypto_ed58b8e10a292839: () => add(webcrypto),
      __wbg_msCrypto_0a36e2ec3a343d26: () => add(undefined),
      __wbg_process_5c1d670bc53614b8: () => add(undefined),
      __wbg_versions_c71aa1626a93e0a1: () => add(undefined),
      __wbg_node_02999533c4ea02e3: () => add(undefined),
      __wbg_require_79b1e9274cde3c87: guarded(() => {
        throw new Error('không có require');
      }),
      __wbg_getRandomValues_bcb4912f16000dc4: guarded((c, arr) => {
        get(c).getRandomValues(get(arr));
      }),
      __wbg_randomFillSync_ab2cfe79ebbf2740: guarded(() => {
        throw new Error('không có randomFillSync');
      }),
    };
  }
}

/** Nạp thư viện từ nội dung tệp; sai mã băm thì từ chối. */
export async function loadZproto(bytes) {
  if (!isZproto(bytes)) throw new Error('tệp zproto không đúng bản đã kiểm');
  const z = new Zproto();
  await z.init(bytes);
  return z;
}
