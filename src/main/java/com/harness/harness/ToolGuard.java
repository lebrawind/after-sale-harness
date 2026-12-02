package com.harness.harness;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * 工具调用的前置拦截 + 执行包装。三层防护，先触发的先生效：
 *   ① 步数预算（总量）——防无限循环
 *   ② 同名同参数 ≤2 次——防原地打转
 *   ③ 连续失败 ≥3 次——防"幻觉参数反复重试"烧 token
 * 每个任务一个实例，不做跨任务共享。
 */
public class ToolGuard {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_SAME_CALL = 2;      // 同名同参最多 2 次：1 次正常 + 1 次容错重试的余量
    private static final int MAX_CONSECUTIVE_FAIL = 3; // 连续失败熔断阈值

    private final int maxSteps;
    private int usedSteps = 0;
    private int consecutiveFailures = 0;
    private final Map<String, Integer> seen = new HashMap<>();

    // 观测计数（评测读取）
    private int blockedByBudget = 0, blockedByRepeat = 0, blockedByStreak = 0, toolErrors = 0;

    public ToolGuard(int maxSteps) { this.maxSteps = maxSteps; }

    /**
     * 返回 null = 放行；返回非 null = 拦截，返回文字将作为"工具结果"回填给模型（引导而非惩罚）
     */
    public synchronized String check(String toolName, String argumentsJson) {
        usedSteps++;
        if (usedSteps > maxSteps) {
            blockedByBudget++;
            return "已达工具调用上限(" + maxSteps + "次)。请基于已有信息立即输出决策 JSON，或设置 needHuman=true。";
        }
        String key = toolName + "|" + canonical(argumentsJson);
        int count = seen.merge(key, 1, Integer::sum);
        if (count > MAX_SAME_CALL) {
            blockedByRepeat++;
            return "你已用相同参数调用 " + toolName + " " + MAX_SAME_CALL
                 + " 次，结果不会改变。请基于已有信息输出决策，或设置 needHuman=true。";
        }
        if (consecutiveFailures >= MAX_CONSECUTIVE_FAIL) {
            blockedByStreak++;
            return "工具调用已连续失败 " + consecutiveFailures + " 次，已熔断。请基于已有信息输出决策，或设置 needHuman=true。";
        }
        return null;
    }

    /** 工具执行成功：重置连续失败计数 */
    public synchronized void recordSuccess() { consecutiveFailures = 0; }

    /** 工具执行失败（异常/拒绝/未找到）：累加连续失败计数 */
    public synchronized void recordFailure() {
        consecutiveFailures++;
        toolErrors++;
    }

    // ---- 观测计数 ----
    public int usedSteps() { return usedSteps; }
    public int blockedByBudget() { return blockedByBudget; }
    public int blockedByRepeat() { return blockedByRepeat; }
    public int blockedByStreak() { return blockedByStreak; }
    public int toolErrors() { return toolErrors; }

    /** 参数规范化：JSON 解析后按 key 排序——{a=1,b=2} 和 {b=2,a=1} 视为同一次调用 */
    private String canonical(String argumentsJson) {
        try {
            Map<String, Object> m = MAPPER.readValue(argumentsJson, Map.class);
            return new TreeMap<>(m).toString();
        } catch (Exception e) {
            return argumentsJson;                    // 解析失败按原文去重，兜底
        }
    }
}
