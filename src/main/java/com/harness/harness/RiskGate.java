package com.harness.harness;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 规则触发的风险门控。与 Agent 自报的 needHuman 是两个独立触发源——
 * 任一命中即挂起。规则类型进代码（要测试、极少变），金额阈值进配置（运营参数、改了不用重编译）。
 */
@Component
public class RiskGate {

    private final double highRiskAmount;

    public RiskGate(@Value("${harness.risk.high-amount-threshold:500}") double highRiskAmount) {
        this.highRiskAmount = highRiskAmount;
    }

    /** 返回非 null = 应挂起人工审批，内容是触发原因（会写进审批单） */
    public String evaluate(Decision d, String saleType) {
        // 触发源 ①：Agent 自省——模型自己说没把握/需要人。置信度低同样不自动执行
        if (d.needHuman()) return "Agent 自行判定需人工：" + d.reason();
        if (d.confidence() < 0.8) return "Agent 置信度不足(" + d.confidence() + ")";

        // 触发源 ②：规则——拒绝类不涉及资金，无需审批
        if (Decision.ACTION_REJECT.equals(d.action())) return null;

        if ("REFUND_ONLY".equals(saleType)) return "仅退款不退货，直接动账";
        if (d.refundAmount() > highRiskAmount) return "退款金额超过阈值 " + highRiskAmount;
        return null;      // 低风险：退货退款且金额小——可自动执行
    }
}
