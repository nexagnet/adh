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
        // Phóng vào các tỉnh có khách (nếu có): cả nước thì tỉnh nhỏ chỉ còn là một chấm.
        var zx0 = 0, zy0 = 0, zx1 = w, zy1 = h, zoomed = false;
        var cx0 = Infinity, cy0 = Infinity, cx1 = -Infinity, cy1 = -Infinity;
        var centers = {};
        geo.features.forEach(function (f) {
            var info = counts[f.properties.code];
            if (!info || !info.c) {
                return;
            }
            var x0 = Infinity, y0 = Infinity, x1 = -Infinity, y1 = -Infinity;
            rings(f.geometry).forEach(function (ring) {
                ring.forEach(function (pt) {
                    var x = (pt[0] - minLon) * k, y = (maxLat - pt[1]) * 40;
                    x0 = Math.min(x0, x); x1 = Math.max(x1, x);
                    y0 = Math.min(y0, y); y1 = Math.max(y1, y);
                });
            });
            centers[f.properties.code] = [(x0 + x1) / 2, (y0 + y1) / 2];
            cx0 = Math.min(cx0, x0); cx1 = Math.max(cx1, x1);
            cy0 = Math.min(cy0, y0); cy1 = Math.max(cy1, y1);
        });
        if (cx1 > cx0 && cy1 > cy0) {
            var pad = Math.max(cx1 - cx0, cy1 - cy0) * 0.35 + 6;
            zx0 = Math.max(0, cx0 - pad); zy0 = Math.max(0, cy0 - pad);
            zx1 = Math.min(w, cx1 + pad); zy1 = Math.min(h, cy1 + pad);
            zoomed = true;
        }
        var svg = document.createElementNS(NS, 'svg');
        svg.setAttribute('viewBox', zx0.toFixed(1) + ' ' + zy0.toFixed(1) + ' ' + (zx1 - zx0).toFixed(1) + ' ' + (zy1 - zy0).toFixed(1));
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
        // Số khách ghi ngay trên từng tỉnh, cỡ chữ theo khung đang xem.
        var fs = Math.max(3, (zx1 - zx0) / 16);
        Object.keys(centers).forEach(function (code) {
            var t = document.createElementNS(NS, 'text');
            t.setAttribute('x', centers[code][0].toFixed(1));
            t.setAttribute('y', (centers[code][1] + fs / 3).toFixed(1));
            t.setAttribute('text-anchor', 'middle');
            t.setAttribute('class', 'mm-n');
            t.setAttribute('font-size', fs.toFixed(1)); // thuộc tính SVG, không phải style nội tuyến (CSP cấm)
            t.textContent = String(counts[code].c);
            svg.appendChild(t);
        });
        if (zoomed) {
            box.classList.add('zoomed');
        }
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
