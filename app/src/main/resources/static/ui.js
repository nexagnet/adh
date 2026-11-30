/*
 * Giao diện dùng chung (một chỗ duy nhất, mọi trang cùng dùng):
 * 1) Thanh phần phụ: các khối có thuộc tính data-sub="Tên ngắn" được chia thành các nút bấm, mỗi lúc chỉ hiện một phần.
 *    Không có JavaScript thì mọi khối vẫn hiện đủ như cũ.
 * 2) Báo lỗi bằng cửa sổ nhỏ: các form gửi đi (POST) được gửi ngầm; lỗi thì hiện cửa sổ nhỏ ngay trên trang,
 *    KHÔNG chuyển trang, không tải lại, giữ nguyên tab, phần đang mở, vị trí cuộn và dữ liệu đang nhập.
 *    Thành công thì làm đúng như trình duyệt vẫn làm (trang mới sau khi lưu), nhưng nhớ lại phần và vị trí cuộn.
 * Form nào cần gửi kiểu cũ thì thêm data-native.
 */
(function () {
    'use strict';

    var STORE = window.sessionStorage;
    function get(key) { try { return STORE.getItem(key); } catch (e) { return null; } }
    function put(key, value) { try { STORE.setItem(key, value); } catch (e) { /* trình duyệt chặn lưu thì bỏ qua */ } }
    function drop(key) { try { STORE.removeItem(key); } catch (e) { /* bỏ qua */ } }
    function pageKey() { return location.pathname + location.search; }

    /* ---------- 1) Thanh phần phụ ---------- */

    function initSubtabs() {
        var sections = Array.prototype.slice.call(document.querySelectorAll('main [data-sub]'));
        if (!sections.length) { return; }
        var labels = [];
        sections.forEach(function (s) { if (labels.indexOf(s.dataset.sub) < 0) { labels.push(s.dataset.sub); } });
        if (labels.length < 2) { return; }

        var bar = document.createElement('div');
        bar.className = 'subtabs';
        bar.setAttribute('role', 'tablist');
        bar.setAttribute('aria-label', 'Các phần của tab này');
        var buttons = labels.map(function (label, i) {
            var b = document.createElement('button');
            b.type = 'button';
            b.className = 'subtab';
            b.setAttribute('role', 'tab');
            b.id = 'subtab-' + i;
            b.dataset.label = label;
            var text = document.createElement('span');
            text.textContent = label;
            b.appendChild(text);
            var badge = sections.map(function (s) { return s.dataset.sub === label ? s.dataset.subBadge : null; })
                .filter(Boolean)[0];
            if (badge) {
                var c = document.createElement('span');
                c.className = 'subtab-count';
                c.textContent = badge;
                b.appendChild(c);
            }
            bar.appendChild(b);
            return b;
        });
        sections[0].parentNode.insertBefore(bar, sections[0]);

        function show(label, remember) {
            sections.forEach(function (s) { s.hidden = s.dataset.sub !== label; });
            buttons.forEach(function (b) {
                var on = b.dataset.label === label;
                b.setAttribute('aria-selected', on ? 'true' : 'false');
                b.tabIndex = on ? 0 : -1;
            });
            if (remember) { put('adh.sub:' + pageKey(), label); }
        }
        function fromHash() {
            if (!location.hash || location.hash.length < 2) { return null; }
            var target;
            try { target = document.getElementById(decodeURIComponent(location.hash.slice(1))); } catch (e) { return null; }
            var host = target && target.closest('[data-sub]');
            return host ? host.dataset.sub : null;
        }

        window.adhShowSub = function (label) { show(label, true); };
        bar.addEventListener('click', function (e) {
            var b = e.target.closest('button.subtab');
            if (b) { show(b.dataset.label, true); }
        });
        bar.addEventListener('keydown', function (e) {
            var i = buttons.indexOf(document.activeElement);
            if (i < 0 || (e.key !== 'ArrowRight' && e.key !== 'ArrowLeft')) { return; }
            e.preventDefault();
            var next = buttons[(i + (e.key === 'ArrowRight' ? 1 : buttons.length - 1)) % buttons.length];
            next.focus();
            show(next.dataset.label, true);
        });
        // Trang có thể được dựng lại sau khi lưu (document.write): chỉ gắn một bộ nghe hashchange cho cả cửa sổ.
        window.adhOnHash = function () {
            var label = fromHash();
            if (label) {
                show(label, true);
                var t = document.getElementById(decodeURIComponent(location.hash.slice(1)));
                if (t) { t.scrollIntoView(); }
            }
        };
        // document.open() gỡ bộ nghe của cửa sổ: gắn lại ở mỗi lần dựng trang, gỡ bản cũ trước để không nhân đôi.
        if (window.adhHashListener) { window.removeEventListener('hashchange', window.adhHashListener); }
        window.adhHashListener = function () { if (window.adhOnHash) { window.adhOnHash(); } };
        window.addEventListener('hashchange', window.adhHashListener);

        var saved = get('adh.sub:' + pageKey());
        var first = fromHash() || (labels.indexOf(saved) >= 0 ? saved : labels[0]);
        show(first, false);
        var t0 = location.hash.length > 1 && fromHash() ? document.getElementById(decodeURIComponent(location.hash.slice(1))) : null;
        if (t0) { t0.scrollIntoView(); }
    }

    /* ---------- 2) Cửa sổ báo lỗi, không chuyển trang ---------- */

    var dialog = null;
    function showError(message, title) {
        if (!dialog) {
            dialog = document.createElement('dialog');
            dialog.className = 'err-dialog';
            dialog.setAttribute('aria-labelledby', 'err-dialog-title');
            var h = document.createElement('h2');
            h.id = 'err-dialog-title';
            var p = document.createElement('p');
            p.className = 'err-dialog-text';
            var note = document.createElement('p');
            note.className = 'muted';
            note.textContent = 'Bạn vẫn đang ở đúng trang và đúng phần vừa làm, dữ liệu đã nhập còn nguyên. Sửa rồi bấm lại.';
            var ok = document.createElement('button');
            ok.type = 'button';
            ok.className = 'btn';
            ok.textContent = 'Đã hiểu';
            ok.addEventListener('click', function () { dialog.close(); });
            dialog.append(h, p, note, ok);
            document.body.appendChild(dialog);
        }
        dialog.querySelector('h2').textContent = title || 'Chưa thực hiện được';
        dialog.querySelector('.err-dialog-text').textContent = message;
        if (typeof dialog.showModal === 'function') {
            if (!dialog.open) { dialog.showModal(); }
        } else {
            window.alert(message);
        }
    }
    window.adhShowError = showError;

    function messageFrom(html, status) {
        try {
            var doc = new DOMParser().parseFromString(html, 'text/html');
            var n = doc.querySelector('.notice.bad');
            if (n && n.textContent.trim()) { return n.textContent.trim().replace(/\s+/g, ' '); }
        } catch (e) { /* dùng câu chung bên dưới */ }
        return status >= 500 ? 'Hệ thống gặp lỗi. Hãy thử lại sau ít phút.' : 'Yêu cầu chưa hợp lệ. Hãy kiểm tra thông tin rồi thử lại.';
    }

    function filenameOf(res) {
        var m = /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(res.headers.get('Content-Disposition') || '');
        try { return m ? decodeURIComponent(m[1]) : 'tai-ve'; } catch (e) { return 'tai-ve'; }
    }

    function replacePage(html, finalUrl) {
        var same = new URL(finalUrl, location.href);
        var key = same.pathname + same.search;
        if (key === pageKey()) {
            put('adh.scroll', JSON.stringify({ k: key, y: window.scrollY }));
            history.replaceState(null, '', finalUrl);
        } else {
            history.pushState(null, '', finalUrl);
        }
        document.open();
        document.write(html);
        document.close();
    }

    function restoreScroll() {
        var raw = get('adh.scroll');
        if (!raw) { return; }
        drop('adh.scroll');
        try {
            var s = JSON.parse(raw);
            if (s.k === pageKey() && !location.hash) { window.scrollTo(0, s.y); }
        } catch (e) { /* bỏ qua */ }
    }

    function sendForm(form, submitter) {
        var method = (submitter && submitter.getAttribute('formmethod')) || form.getAttribute('method') || 'get';
        if (method.toLowerCase() !== 'post') { return false; }
        var action = (submitter && submitter.getAttribute('formaction')) || form.getAttribute('action') || location.href;
        var url = new URL(action, location.href);
        if (url.origin !== location.origin) { return false; }
        if (form.hasAttribute('data-native') || (form.target && form.target !== '_self')) { return false; }
        if (submitter && (submitter.hasAttribute('data-native') || (submitter.formTarget && submitter.formTarget !== '_self'))) { return false; }
        return url;
    }

    document.addEventListener('submit', function (e) {
        if (e.defaultPrevented || !window.fetch || !window.FormData) { return; }
        var form = e.target;
        if (!(form instanceof HTMLFormElement)) { return; }
        var url = sendForm(form, e.submitter);
        if (!url) { return; }
        e.preventDefault();
        if (form.dataset.busy === '1') { return; }
        form.dataset.busy = '1';
        var submitter = e.submitter;
        var wasDisabled = submitter ? submitter.disabled : false;
        if (submitter) { submitter.disabled = true; submitter.setAttribute('aria-busy', 'true'); }
        function done() {
            delete form.dataset.busy;
            if (submitter) { submitter.disabled = wasDisabled; submitter.removeAttribute('aria-busy'); }
        }

        var enctype = (submitter && submitter.getAttribute('formenctype')) || form.getAttribute('enctype') || '';
        var body = enctype.indexOf('multipart') >= 0 ? new FormData(form, submitter) : new URLSearchParams(new FormData(form, submitter));
        fetch(url.href, {
            method: 'POST',
            body: body,
            credentials: 'same-origin',
            headers: { 'X-Adh-Fetch': '1', 'Accept': 'text/html,application/xhtml+xml' }
        }).then(function (res) {
            var type = res.headers.get('Content-Type') || '';
            if (res.headers.get('Content-Disposition') || type.indexOf('text/html') < 0) {
                return res.blob().then(function (blob) {
                    done();
                    if (!res.ok) { showError('Yêu cầu chưa thực hiện được (mã ' + res.status + ').'); return; }
                    var a = document.createElement('a');
                    a.href = URL.createObjectURL(blob);
                    a.download = filenameOf(res);
                    document.body.appendChild(a);
                    a.click();
                    a.remove();
                    setTimeout(function () { URL.revokeObjectURL(a.href); }, 10000);
                });
            }
            return res.text().then(function (html) {
                if (res.redirected && /\/login\b/.test(new URL(res.url).pathname)) { location.href = res.url; return; }
                if (!res.ok) { done(); showError(messageFrom(html, res.status)); return; }
                replacePage(html, res.url);
            });
        }).catch(function () {
            done();
            showError('Không kết nối được tới máy chủ. Hãy kiểm tra mạng rồi bấm lại; dữ liệu bạn nhập vẫn còn nguyên.', 'Chưa gửi được');
        });
    });

    // Ô bắt buộc nằm trong phần đang ẩn: mở phần đó ra để trình duyệt chỉ đúng ô còn thiếu.
    document.addEventListener('invalid', function (e) {
        var host = e.target && e.target.closest ? e.target.closest('[data-sub]') : null;
        if (host && host.hidden && window.adhShowSub) { window.adhShowSub(host.dataset.sub); }
    }, true);

    function init() {
        initSubtabs();
        restoreScroll();
        // Trang vừa nạp có sẵn thông báo lỗi do máy chủ ghi (data-popup-error): hiện luôn thành cửa sổ nhỏ, khối chữ trên trang vẫn giữ.
        var pop = document.querySelector('[data-popup-error]');
        if (pop && pop.textContent.trim()) { showError(pop.textContent.trim().replace(/\s+/g, ' ')); }
    }
    if (document.readyState === 'loading') { document.addEventListener('DOMContentLoaded', init); } else { init(); }
})();
