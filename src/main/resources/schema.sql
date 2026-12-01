CREATE TABLE IF NOT EXISTS after_sale_task (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id     VARCHAR(64)  NOT NULL,
    user_id      VARCHAR(64)  NOT NULL,
    sale_type    VARCHAR(20)  NOT NULL,          -- REFUND_ONLY / RETURN_REFUND
    reason       TEXT,
    state        VARCHAR(30)  NOT NULL,          -- 当前状态 = checkpoint
    context_json LONGTEXT,                       -- 已收集信息 + 决策结果
    approval_id  BIGINT NULL,                    -- 关联审批单（M2 挂起后才有）
    created_at   DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at   DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_order (order_id)
);

CREATE TABLE IF NOT EXISTS approval (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    task_id     BIGINT NOT NULL,
    action      VARCHAR(40) NOT NULL,             -- 如 APPROVE_REFUND
    payload_json LONGTEXT,                        -- 要执行的动作参数
    status      VARCHAR(20) NOT NULL,             -- PENDING / APPROVED / REJECTED
    created_at  DATETIME DEFAULT CURRENT_TIMESTAMP,
    decided_at  DATETIME NULL,
    KEY idx_task (task_id)
);

CREATE TABLE IF NOT EXISTS state_audit_log (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    task_id    BIGINT NOT NULL,
    from_state VARCHAR(30),
    to_state   VARCHAR(30) NOT NULL,
    operator   VARCHAR(30) NOT NULL,              -- SYSTEM / AGENT / ADMIN
    detail     VARCHAR(255),
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    KEY idx_task (task_id)
);
