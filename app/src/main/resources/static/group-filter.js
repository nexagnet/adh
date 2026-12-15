// Trang Nhóm Zalo: tìm theo tên/khu vực và lọc nhanh theo trạng thái. Lọc ngay trên máy, không gọi lại máy chủ.
(function () {
    var bar = document.querySelector('[data-group-filter]');
    if (!bar) return;
    var search = bar.querySelector('input[type=search]');
    var chips = Array.prototype.slice.call(bar.querySelectorAll('button[data-filter]'));
    var empty = document.querySelector('[data-group-empty]');
    var cards = Array.prototype.slice.call(document.querySelectorAll('.gcard[data-text]'));
    var sections = Array.prototype.slice.call(document.querySelectorAll('.gsection'));
    var active = 'all';

    function norm(s) {
        return s.normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/đ/g, 'd').replace(/Đ/g, 'd').toLowerCase().replace(/\s+/g, ' ').trim();
    }
    function matches(card, q) {
        if (q && norm(card.getAttribute('data-text')).indexOf(q) < 0) return false;
        switch (active) {
            case 'attn': return card.getAttribute('data-attn') === '1';
            case 'open': return card.getAttribute('data-status') === 'open';
            case 'full': return card.getAttribute('data-status') === 'full';
            case 'closed': return card.getAttribute('data-status') === 'closed';
            case 'share': return card.getAttribute('data-share') === '1';
            default: return true;
        }
    }
    function apply() {
        var q = norm(search ? search.value : '');
        var filtering = q !== '' || active !== 'all';
        var shown = 0;
        cards.forEach(function (c) {
            var ok = matches(c, q);
            c.hidden = !ok;
            if (ok) shown++;
        });
        sections.forEach(function (s) {
            var any = s.querySelector('.gcard:not([hidden])');
            s.hidden = filtering && !any;
        });
        if (empty) empty.hidden = !(filtering && shown === 0);
    }
    chips.forEach(function (b) {
        b.addEventListener('click', function () {
            active = b.getAttribute('data-filter');
            chips.forEach(function (x) {
                var on = x === b;
                x.classList.toggle('on', on);
                x.setAttribute('aria-pressed', on ? 'true' : 'false');
            });
            apply();
        });
    });
    if (search) search.addEventListener('input', apply);
})();
