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

    /** 按工具名路由执行；模型给的工具名必须是注册过的，否则返回错误文本（不抛异常） */
    public String execute(ToolExecutionRequest request) {
        ToolExecutor ex = delegates.get(request.name());
        if (ex == null) return "未知工具：" + request.name();
        return ex.execute(request, null);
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
