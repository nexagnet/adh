-- Lệch trạng thái Zalo (29/11/2026): ghi lần cuối thấy khách còn trong danh sách bạn của đúng tài khoản phụ,
-- và dấu "đã xem" cho từng lần lệch. Chỉ đọc từ Zalo; không gửi gì.
CREATE TABLE zalo_friend_presence (
    account_id bigint NOT NULL REFERENCES zalo_account(id),
    invitation_id bigint NOT NULL REFERENCES invitation(id) ON DELETE CASCADE,
    checked_at timestamptz NOT NULL,
    last_seen_at timestamptz,
    missing_since timestamptz,
    missing_checks smallint NOT NULL DEFAULT 0,
    PRIMARY KEY (account_id, invitation_id)
);

CREATE TABLE zalo_drift_ack (
    invitation_id bigint NOT NULL REFERENCES invitation(id) ON DELETE CASCADE,
    kind text NOT NULL CHECK (kind IN ('INVITE_GONE', 'UNFRIENDED')),
    since timestamptz NOT NULL,
    acked_at timestamptz NOT NULL DEFAULT now(),
    acked_by text,
    PRIMARY KEY (invitation_id, kind, since)
);
