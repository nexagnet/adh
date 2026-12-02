package vn.shop.crm.jt;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Máy chủ J&T giả trên localhost: ghi lại yêu cầu, trả lần lượt các câu trả lời đã xếp sẵn. Chỉ dùng khóa giả. */
final class FakeJt implements AutoCloseable {

    record Call(String path, String apiAccount, String digest, String timestamp, String bizContent) {
    }

    private record Reply(int status, String body) {
    }

    final List<Call> calls = new ArrayList<>();
    private final Deque<Reply> replies = new ArrayDeque<>();
    private final HttpServer server;

    FakeJt() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            calls.add(new Call(ex.getRequestURI().getPath(), ex.getRequestHeaders().getFirst("apiAccount"),
                    ex.getRequestHeaders().getFirst("digest"), ex.getRequestHeaders().getFirst("timestamp"),
                    URLDecoder.decode(body.substring("bizContent=".length()), StandardCharsets.UTF_8)));
            Reply r = replies.isEmpty() ? new Reply(200, "{\"code\":\"999002000\",\"msg\":\"Data not found\"}") : replies.poll();
            byte[] out = r.body().getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(r.status(), out.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/api";
    }

    FakeJt reply(String body) {
        replies.add(new Reply(200, body));
        return this;
    }

    FakeJt status(int status) {
        replies.add(new Reply(status, "loi"));
        return this;
    }

    FakeJt ok(String dataJson) {
        return reply("{\"code\":\"1\",\"msg\":\"success\",\"data\":" + dataJson + "}");
    }

    void reset() {
        calls.clear();
        replies.clear();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
