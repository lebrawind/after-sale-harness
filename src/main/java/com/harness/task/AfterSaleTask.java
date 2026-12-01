package com.harness.task;

/** 售后任务的完整快照：state 是 checkpoint，context_json 是走到这一步攒下的所有信息 */
public class AfterSaleTask {
    private Long id;
    private String orderId;
    private String userId;
    private String saleType;        // REFUND_ONLY / RETURN_REFUND
    private String reason;          // 用户原话
    private String state;           // TaskState 的名字
    private String contextJson;     // 已收集信息 + 决策结果
    private Long approvalId;        // 关联审批单（M2 挂起后才有）

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getOrderId() { return orderId; }
    public void setOrderId(String orderId) { this.orderId = orderId; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getSaleType() { return saleType; }
    public void setSaleType(String saleType) { this.saleType = saleType; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getState() { return state; }
    public void setState(String state) { this.state = state; }
    public String getContextJson() { return contextJson; }
    public void setContextJson(String contextJson) { this.contextJson = contextJson; }
    public Long getApprovalId() { return approvalId; }
    public void setApprovalId(Long approvalId) { this.approvalId = approvalId; }
}
