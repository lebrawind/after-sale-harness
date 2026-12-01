package com.harness.harness;

import com.harness.tool.ToolScope;

/** 纯静态工具类：当前任务的作用域。ThreadLocal 用完必须 clear——防内存泄漏更防权限泄漏 */
public final class ToolScopeInjector {

    private static final ThreadLocal<ToolScope> CURRENT = new ThreadLocal<>();

    private ToolScopeInjector() {}

    public static void set(ToolScope scope) { CURRENT.set(scope); }
    public static void clear() { CURRENT.remove(); }
    public static ToolScope current() { return CURRENT.get(); }
}
