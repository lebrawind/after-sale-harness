package com.harness.harness;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Agent 决策的结构化表示。LLM 输出的是文本，Harness 要做门控就必须把它变成可校验的对象——
 * 这一层同时承担"输出校验"：解析失败/字段非法的决策一律视为不可信，转人工。
 */
public record Decision(
        boolean eligible,
        String action,
        double refundAmount,
        String reason,
        double confidence,
        boolean needHuman) {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static final String ACTION_REFUND_FULL = "REFUND_FULL";
    public static final String ACTION_REFUND_PARTIAL = "REFUND_PARTIAL";
    public static final String ACTION_RETURN_THEN_REFUND = "RETURN_THEN_REFUND";
    public static final String ACTION_REJECT = "REJECT";

    /**
     * 从模型输出解析决策。
     * 容错点：模型可能把 JSON 包在 ```json 代码块里或前后带说明文字——截取第一个 { 到最后一个 } 之间。
     * 任何解析失败都返回 untrusted()，不抛异常：模型输出不合规 = 转人工，不是系统故障。
     */
    public static Decision parse(String raw) {
        try {
            String body = extractJsonObject(raw);
            JsonNode n = MAPPER.readTree(body);
            String action = n.path("action").asText("");
            if (!isValidAction(action)) return untrusted("action 非法: " + action);
            double confidence = n.path("confidence").asDouble(0);
            if (confidence < 0 || confidence > 1) return untrusted("confidence 越界: " + confidence);
            double amount = n.path("refundAmount").asDouble(0);
            if (amount < 0) return untrusted("refundAmount 为负");
            return new Decision(
                    n.path("eligible").asBoolean(false),
                    action,
                    amount,
                    n.path("reason").asText(""),
                    confidence,
                    n.path("needHuman").asBoolean(false));
        } catch (Exception e) {
            return untrusted("输出不是合法 JSON");
        }
    }

    /** 模型输出不可信时的兜底决策：永远转人工，永不自动执行 */
    public static Decision untrusted(String why) {
        return new Decision(false, ACTION_REJECT, 0, "模型输出不可信：" + why, 0.0, true);
    }

    private static boolean isValidAction(String action) {
        return ACTION_REFUND_FULL.equals(action) || ACTION_REFUND_PARTIAL.equals(action)
                || ACTION_RETURN_THEN_REFUND.equals(action) || ACTION_REJECT.equals(action);
    }

    private static String extractJsonObject(String raw) {
        if (raw == null) return "";
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        return (start >= 0 && end > start) ? raw.substring(start, end + 1) : raw;
    }
}
