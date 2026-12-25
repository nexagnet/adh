// Trang Tin nhắn khách: cuộn cuộc trò chuyện xuống tin mới nhất và đưa khách đang xem vào tầm mắt ở danh sách. Chỉ cuộn, không gửi gì.
(function () {
    var box = document.getElementById('chat-scroll');
    if (box) {
        box.scrollTop = box.scrollHeight;
    }
    var list = document.querySelector('.chat-list');
    var item = list && list.querySelector('.chat-item[aria-current]');
    if (item && item.offsetTop + item.offsetHeight > list.clientHeight) {
        list.scrollTop = item.offsetTop - list.clientHeight / 2;
    }
})();
