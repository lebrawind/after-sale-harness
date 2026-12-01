package com.harness.harness;

import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 全局 token 累计器。评测用差值法：任务前快照、任务后快照，相减 = 该任务消耗。
 * 为什么必须全局：Listener 回调里没有“当前属于哪个任务”的上下文，只能先累加再差分。
 */
public final class TokenUsageCounter {

    private static final AtomicLong TOTAL = new AtomicLong();

    private TokenUsageCounter() {}

    public static long total() { return TOTAL.get(); }
    public static void reset() { TOTAL.set(0); }
    public static void add(long n) { TOTAL.addAndGet(n); }

    /** 注册到 ChatModel 上，每次响应累加 usage */
    public static class Listener implements ChatModelListener {
        @Override
        public void onResponse(ChatModelResponseContext ctx) {
            try {
                var usage = ctx.chatResponse().metadata().tokenUsage();
                if (usage != null) TOTAL.addAndGet(usage.totalTokenCount());
            } catch (Exception ignored) {
                // 模型未返回 usage 时不影响主流程
            }
        }
    }
}