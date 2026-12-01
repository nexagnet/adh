// Trang Lịch sử tin nhắn: mở cuộc trò chuyện thì cuộn xuống tin mới nhất, như khung chat Zalo. Chỉ cuộn, không gửi gì.
(function () {
    var box = document.getElementById('chat-scroll');
    if (box) {
        box.scrollTop = box.scrollHeight;
    }
})();
