package com.harness.harness;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Agent 治理的单测——不依赖 LLM，验证"幻觉工具调用"的三类兜底：
 *   ① 未知工具名 → 回填合法清单；② 错误返回 → 可识别为失败；③ 连续失败 → 熔断。
 *
 * 同时锁定一个框架行为：DefaultToolExecutor 会吞掉工具方法抛出的异常，
 * 把 e.getMessage() 当正常返回值——这就是为什么本项目约定工具方法不抛异常、错误用前缀字符串。
 */
public class ToolGovernanceTest {

    /** 测试用工具：按约定返回带前缀的错误字符串，不抛异常 */
    public static class FakeTools {
        @Tool("测试工具")
        public String probe(@P("参数") String arg) {
            if ("reject".equals(arg)) return "拒绝：越权查询";
            if ("none".equals(arg)) return "未找到订单：X";
            if ("bad".equals(arg)) return "参数错误：订单号不能为空";
            if ("boom".equals(arg)) throw new IllegalStateException("下游服务不可用");   // 反例：违反约定
            return "{\"ok\":true,\"arg\":\"" + arg + "\"}";
        }
    }

    private static ToolExecutorWithScope executor() {
        return new ToolExecutorWithScope().register(new FakeTools());
    }

    private static ToolExecutionRequest req(String args) {
        return ToolExecutionRequest.builder().name("probe").arguments(args).build();
    }

    @Test
    public void unknownTool_returnsValidToolList() {
        String r = executor().execute(ToolExecutionRequest.builder()
                .name("查天气").arguments("{}").build());
        assertTrue(r.startsWith("错误：未知工具"), r);
        assertTrue(r.contains("probe"), "应回填合法工具名让模型自纠: " + r);
        assertTrue(ToolExecutorWithScope.isFailure(r));
    }

    @Test
    public void frameworkSwallowsToolException_messageComesBackAsPlainText() {
        // 锁定框架行为：工具方法抛的异常不会传到 execute()，返回值就是裸的 e.getMessage()
        String r = executor().execute(req("{\"arg\":\"boom\"}"));
        assertEquals("下游服务不可用", r);
        assertFalse(ToolExecutorWithScope.isFailure(r),
                "这正是危险所在：异常文本看起来像正常返回，熔断识别不出来——所以约定工具不抛异常");
    }

    @Test
    public void badJsonArguments_becomesReadableError() {
        String r = executor().execute(req("not-json"));
        assertTrue(ToolExecutorWithScope.isFailure(r), r);
    }

    @Test
    public void errorPrefixes_countAsFailure() {
        assertTrue(ToolExecutorWithScope.isFailure("拒绝：越权查询"));
        assertTrue(ToolExecutorWithScope.isFailure("未找到订单：X"));
        assertTrue(ToolExecutorWithScope.isFailure("参数错误：订单号不能为空"));
        assertTrue(ToolExecutorWithScope.isFailure("错误：未知工具"));
        assertFalse(ToolExecutorWithScope.isFailure("{\"ok\":true}"));
        assertTrue(ToolExecutorWithScope.isFailure(null));
    }

    @Test
    public void consecutiveFailures_tripBreaker() {
        ToolGuard g = new ToolGuard(10);
        assertNull(g.check("probe", "{\"arg\":\"a\"}"));
        g.recordFailure();
        assertNull(g.check("probe", "{\"arg\":\"b\"}"));
        g.recordFailure();
        assertNull(g.check("probe", "{\"arg\":\"c\"}"));
        g.recordFailure();                       // 第 3 次失败
        String blocked = g.check("probe", "{\"arg\":\"d\"}");
        assertNotNull(blocked, "连续 3 次失败后应熔断");
        assertTrue(blocked.contains("熔断"), blocked);
        assertEquals(1, g.blockedByStreak());
        assertEquals(3, g.toolErrors());
    }

    @Test
    public void successResetsStreak() {
        ToolGuard g = new ToolGuard(10);
        g.recordFailure();
        g.recordFailure();
        g.recordSuccess();                       // 成功一次就清零
        assertNull(g.check("probe", "{\"arg\":\"x\"}"));
    }

    @Test
    public void stepBudget_blocksWhenExhausted() {
        ToolGuard g = new ToolGuard(2);
        assertNull(g.check("a", "{}"));
        assertNull(g.check("b", "{}"));
        String blocked = g.check("c", "{}");     // 第 3 步超预算
        assertNotNull(blocked);
        assertTrue(blocked.contains("上限"), blocked);
        assertEquals(1, g.blockedByBudget());
    }

    @Test
    public void repeatSameCall_blocksAfterTwo() {
        ToolGuard g = new ToolGuard(10);
        assertNull(g.check("probe", "{\"b\":2,\"a\":1}"));
        assertNull(g.check("probe", "{\"a\":1,\"b\":2}"));   // key 顺序不同视为同一调用
        String blocked = g.check("probe", "{\"a\":1,\"b\":2}");
        assertNotNull(blocked, "同参第 3 次应被拦");
        assertEquals(1, g.blockedByRepeat());
    }

    @Test
    public void truncate_capsToolResultLength() {
        String long_ = "x".repeat(5000);
        String t = AdjudicatorAgent.truncate(long_);
        assertTrue(t.length() < 5000);
        assertTrue(t.contains("已截断"));
        assertEquals("short", AdjudicatorAgent.truncate("short"));
        assertEquals("", AdjudicatorAgent.truncate(null));
    }
}
