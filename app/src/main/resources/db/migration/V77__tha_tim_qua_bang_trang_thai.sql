-- Ba làn, bước 6 (ADR-0003 mục 6): làn hiểu không ghi lên Zalo nữa. Muốn thả tim thì để lại yêu cầu ở dòng trạng thái của đúng tin đó, làn gửi
-- thực hiện. WAITING = chờ làn gửi; TRIED = đã lấy ra làm một lần (thành công hay không cũng không làm lại). Không có chữ hay mã Zalo.
ALTER TABLE zalo_inbound_task ADD COLUMN heart TEXT CHECK (heart IN ('WAITING', 'TRIED'));
CREATE INDEX idx_zalo_inbound_task_heart ON zalo_inbound_task (account_id, message_id) WHERE heart = 'WAITING';
