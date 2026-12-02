package vn.shop.crm.jt;

import tools.jackson.databind.JsonNode;

/**
 * Kết quả một lượt gọi J&T. {@link Unknown} nghĩa là KHÔNG BIẾT J&T đã nhận yêu cầu hay chưa (hết giờ, đứt mạng, trả lời lạ):
 * bên gọi không được tự gọi lại một việc làm thay đổi dữ liệu.
 */
public sealed interface JtResult {

    record Ok(JsonNode data) implements JtResult {
    }

    /** J&T trả lời rõ là không nhận. */
    record Rejected(String code, String message) implements JtResult {
    }

    record Unknown(String reason) implements JtResult {
    }
}
