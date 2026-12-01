package com.harness.task;

/** 喂给裁决 Agent 的最小必要上下文。不携带任何其他字段——最小必要上下文原则 */
public record AfterSaleTaskView(String orderId, String userId, String saleType, String reason) {

    /** 拼成自然语言交给模型 */
    public String toPromptText() {
        return "售后申请：订单 %s，用户 %s，售后类型 %s，用户原因：「%s」。请先按需查询信息，再给出处理决策。"
                .formatted(orderId, userId, saleType, reason);
    }
}
