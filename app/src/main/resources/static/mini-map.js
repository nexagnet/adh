// Bản đồ nhỏ theo tỉnh (thẻ đề xuất của AI, xem trước chiến dịch, chi tiết chiến dịch): tô tỉnh theo số khách khớp (chỉ số đếm theo tỉnh, không có dữ liệu khách). Vẽ bằng SVG từ tệp ranh giới sẵn có,
// không cần tải nền bản đồ từ bên ngoài. Bảng bên cạnh vẫn có đủ số khi không chạy được script.
(function () {
    var NS = 'http://www.w3.org/2000/svg';
    var source = null;

    function load(url) {
        if (!source) {
            source = fetch(url, { credentials: 'same-origin' }).then(function (r) {
                if (!r.ok) {
                    throw new Error('geojson');
                }
                return r.json();
            });
        }
        return source;
    }

    function rings(geometry) {
        if (geometry.type === 'Polygon') {
            return geometry.coordinates;
        }
        var out = [];
        if (geometry.type === 'MultiPolygon') {
            geometry.coordinates.forEach(function (poly) {
                poly.forEach(function (ring) {
                    out.push(ring);
                });
            });
        }
        return out;
    }

    function level(count, max) {
        if (!count || !max) {
            return 0;
        }
        return Math.max(1, Math.min(4, Math.ceil(4 * count / max)));
    }

    function draw(box, geo) {
        var counts = {};
        try {
            counts = JSON.parse(box.getAttribute('data-counts') || '{}');
        } catch (e) {
            counts = {};
        }
        var max = 0;
        Object.keys(counts).forEach(function (k) {
            max = Math.max(max, counts[k].c || 0);
        });
        var minLon = 180, maxLon = -180, minLat = 90, maxLat = -90;
        geo.features.forEach(function (f) {
            rings(f.geometry).forEach(function (ring) {
                ring.forEach(function (pt) {
                    minLon = Math.min(minLon, pt[0]);
                    maxLon = Math.max(maxLon, pt[0]);
                    minLat = Math.min(minLat, pt[1]);
                    maxLat = Math.max(maxLat, pt[1]);
                });
            });
        });
        var k = Math.cos(16 * Math.PI / 180) * 40;
        var w = (maxLon - minLon) * k, h = (maxLat - minLat) * 40;
        var svg = document.createElementNS(NS, 'svg');
        svg.setAttribute('viewBox', '0 0 ' + w.toFixed(1) + ' ' + h.toFixed(1));
        svg.setAttribute('class', 'mini-map-svg');
        svg.setAttribute('aria-hidden', 'true');
        geo.features.forEach(function (f) {
            var d = '';
            rings(f.geometry).forEach(function (ring) {
                ring.forEach(function (pt, i) {
                    d += (i ? 'L' : 'M') + ((pt[0] - minLon) * k).toFixed(1) + ' ' + ((maxLat - pt[1]) * 40).toFixed(1);
                });
                d += 'Z';
            });
            var info = counts[f.properties.code];
            var path = document.createElementNS(NS, 'path');
            path.setAttribute('d', d);
            path.setAttribute('class', 'mm-p lv' + level(info ? info.c : 0, max));
            var title = document.createElementNS(NS, 'title');
            title.textContent = info ? info.n + ': ' + info.c + ' khách' : '';
            path.appendChild(title);
            svg.appendChild(path);
        });
        box.appendChild(svg);
    }

    // Vẽ mọi bản đồ chưa vẽ trong một vùng của trang (mặc định cả trang); trang chèn đoạn mới bằng fetch gọi lại hàm này.
    function init(root) {
        var boxes = (root || document).querySelectorAll('.mini-map[data-geojson]:not([data-drawn])');
        Array.prototype.forEach.call(boxes, function (box) {
            box.setAttribute('data-drawn', '1');
            load(box.getAttribute('data-geojson')).then(function (geo) {
                draw(box, geo);
            }).catch(function () {
                box.textContent = '';
            });
        });
    }

    window.initMiniMaps = init;
    init(document);
})();
