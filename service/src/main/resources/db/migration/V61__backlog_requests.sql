-- Users without admin rights propose backlog work here; it reaches the backlog only after an admin approves it.
CREATE TABLE backlog_request (
 id VARCHAR(100) PRIMARY KEY, requester VARCHAR(100) NOT NULL,
 title VARCHAR(300) NOT NULL, description CLOB NOT NULL, task_category VARCHAR(20) NOT NULL,
 roadmap_id VARCHAR(100), created_at VARCHAR(40) NOT NULL,
 status VARCHAR(20) NOT NULL CHECK(status IN ('PENDING','APPROVED','REJECTED')),
 decided_at VARCHAR(40), decided_by VARCHAR(100), decision_note VARCHAR(1000), backlog_id VARCHAR(100)
);
CREATE INDEX backlog_request_status ON backlog_request(status,created_at);
CREATE INDEX backlog_request_requester ON backlog_request(requester,created_at);