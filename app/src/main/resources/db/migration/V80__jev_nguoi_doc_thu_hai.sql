-- Jev (TypeSafe AI) làm "người đọc thứ hai" cho tin riêng của khách (D24). Hai bảng, KHÔNG chứa chữ của khách, tên, số điện thoại hay mã Zalo:
--   jev_usage            đếm lượt gọi Jev mỗi ngày (giữ trần chi phí), giống ai_usage.
--   inbox_second_reading mỗi tin khách một dòng: xác suất Jev đưa ra cạnh nhãn DeepSeek đã gắn cho cùng tin, để so sánh và đo chất lượng.
--                        Xóa theo dòng tin (90 ngày, hoặc xóa khách) nhờ khóa ngoại.
--   acted: NONE = chỉ ghi (chế độ bóng); HOLD_STOP / HANDOFF_STOP / HANDOFF_SAFETY = ở chế độ TIGHTEN, Jev đã làm chặt hơn (không bao giờ nới).
CREATE TABLE jev_usage (
    day      DATE PRIMARY KEY,
    calls    INT NOT NULL DEFAULT 0,
    failures INT NOT NULL DEFAULT 0
);

CREATE TABLE inbox_second_reading (
    id                  BIGSERIAL PRIMARY KEY,
    message_id          BIGINT       NOT NULL UNIQUE REFERENCES zalo_message (id) ON DELETE CASCADE,
    account_id          BIGINT       NOT NULL REFERENCES zalo_account (id),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    route               TEXT         NOT NULL CHECK (route IN ('ACTIVE', 'JOINED')),
    mode                TEXT         NOT NULL CHECK (mode IN ('SHADOW', 'TIGHTEN')),
    model               TEXT         NOT NULL,
    prompt_version      TEXT         NOT NULL,
    deepseek_outcome    TEXT         NOT NULL,
    deepseek_label      TEXT,
    deepseek_confidence NUMERIC(4, 3),
    jev_intent          TEXT         NOT NULL,
    jev_intent_conf     NUMERIC(4, 3) NOT NULL,
    p_tu_choi           NUMERIC(4, 3) NOT NULL,
    p_khieu_nai         NUMERIC(4, 3) NOT NULL,
    p_muon_mua          NUMERIC(4, 3) NOT NULL,
    p_cau_hoi           NUMERIC(4, 3) NOT NULL,
    p_dong_y            NUMERIC(4, 3) NOT NULL,
    p_khac              NUMERIC(4, 3) NOT NULL,
    p_khong_ro          NUMERIC(4, 3) NOT NULL,
    p_stop              NUMERIC(4, 3) NOT NULL,
    p_human             NUMERIC(4, 3) NOT NULL,
    p_safety            NUMERIC(4, 3) NOT NULL,
    urgency             NUMERIC(4, 3) NOT NULL,
    latency_ms          INT          NOT NULL,
    acted               TEXT         NOT NULL DEFAULT 'NONE' CHECK (acted IN ('NONE', 'HOLD_STOP', 'HANDOFF_STOP', 'HANDOFF_SAFETY'))
);
CREATE INDEX idx_inbox_second_reading_created ON inbox_second_reading (created_at);
