-- V5는 attendance_event를 열 단위로만 읽게 한다(접속 IP는 읽지 않음). V48의 근거 신청 열도 읽어야 사외 기록을 표시할 수 있다.
GRANT SELECT (outside_request_id) ON tna.attendance_event TO tna_app;
