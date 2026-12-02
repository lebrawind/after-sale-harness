package com.harness.harness;

import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import dev.langchain4j.service.tool.DefaultToolExecutor;
import dev.langchain4j.service.tool.ToolExecutor;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 聚合多个 @Tool 对象：按工具名路由执行。
 * ToolScope 不在工具方法参数里（模型填不了它），由工具方法内部从 ToolScopeInjector 自取。
 *
 * 错误约定（重要）：
 *   LangChain4j 的 DefaultToolExecutor 会吞掉工具方法抛出的异常，把 e.getMessage() 当作正常返回值——
 *   没有"错误"标记，模型会把异常文本当业务信息继续裁决，熔断也永远不会触发。
 *   所以本项目约定：工具方法**不抛异常**，错误一律返回带前缀的字符串（错误：/ 拒绝：/ 未找到 / 参数错误：），
 *   isFailure() 按前缀识别。execute() 里的 try-catch 只兜底框架自身异常（如参数反序列化失败）。
 */
public class ToolExecutorWithScope {

    private final Map<String, ToolExecutor> delegates = new HashMap<>();
    private final List<ToolSpecification> specs = new ArrayList<>();

    public ToolExecutorWithScope register(Object... toolObjects) {
        for (Object obj : toolObjects) {
            for (ToolSpecification spec : ToolSpecifications.toolSpecificationsFrom(obj)) {
                Method m = findToolMethod(obj, spec.name());
                delegates.put(spec.name(), new DefaultToolExecutor(obj, m));
                specs.add(spec);
            }
        }
        return this;
    }

    public List<ToolSpecification> specifications() {
        return List.copyOf(specs);
    }

    /**
     * 按工具名路由执行。两类"幻觉"都在这里兜住，绝不向上抛异常：
     *   ① 未注册的工具名 → 回填合法工具清单，让模型自纠；
     *   ② 框架层异常（参数反序列化失败等）→ 转为可读错误文本回填。
     */
    public String execute(ToolExecutionRequest request) {
        ToolExecutor ex = delegates.get(request.name());
        if (ex == null) {
            return "错误：未知工具 \"" + request.name() + "\"。可用工具：" + String.join(", ", delegates.keySet());
        }
        try {
            return ex.execute(request, null);
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return "错误：工具 " + request.name() + " 执行失败：" + msg + "。请检查参数后重试，或基于已有信息输出决策。";
        }
    }

    /** 工具返回是否算失败：按约定前缀识别（见类注释） */
    public static boolean isFailure(String result) {
        if (result == null) return true;
        return result.startsWith("错误：") || result.startsWith("拒绝：")
                || result.startsWith("未找到") || result.startsWith("参数错误：");
    }

    private Method findToolMethod(Object obj, String toolName) {
        for (Method m : obj.getClass().getDeclaredMethods()) {
            if (m.isAnnotationPresent(Tool.class) && m.getName().equals(toolName)) {
                return m;
            }
        }
        throw new IllegalStateException("找不到工具方法: " + toolName);
    }
}
