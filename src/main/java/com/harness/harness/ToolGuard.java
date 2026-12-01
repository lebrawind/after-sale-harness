package com.harness.harness;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * 工具调用的前置拦截：步数预算（总量）+ 重复检测（质量）。两层先触发的先生效。
 * 每个任务一个实例，不做跨任务共享。
 */
public class ToolGuard {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_SAME_CALL = 2;      // 同名同参数最多 2 次：1 次正常 + 1 次容错重试的余量

    private final int maxSteps;
    private int usedSteps = 0;
    private final Map<String, Integer> seen = new HashMap<>();

    public ToolGuard(int maxSteps) { this.maxSteps = maxSteps; }

    /**
     * 返回 null = 放行；返回非 null = 拦截，返回文字将作为"工具结果"回填给模型（引导而非惩罚）
     */
    public synchronized String check(String toolName, String argumentsJson) {
        usedSteps++;
        if (usedSteps > maxSteps) {
            return "已达工具调用上限(" + maxSteps + "次)。请基于已有信息立即输出决策 JSON，或设置 needHuman=true。";
        }
        String key = toolName + "|" + canonical(argumentsJson);
        int count = seen.merge(key, 1, Integer::sum);
        if (count > MAX_SAME_CALL) {
            return "你已用相同参数调用 " + toolName + " " + MAX_SAME_CALL
                 + " 次，结果不会改变。请基于已有信息输出决策，或设置 needHuman=true。";
        }
        return null;
    }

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
