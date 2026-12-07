package com.harness.statemachine;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class StateMachineTest {

    @Test
    void 主链路全部合法() {
        assertDoesNotThrow(() -> {
            TaskState.check(TaskState.RECEIVED, TaskState.COLLECTING);
            TaskState.check(TaskState.COLLECTING, TaskState.DECIDING);
            TaskState.check(TaskState.DECIDING, TaskState.PENDING_APPROVAL);
            TaskState.check(TaskState.PENDING_APPROVAL, TaskState.EXECUTING);
            TaskState.check(TaskState.EXECUTING, TaskState.DONE);
        });
    }

    @Test
    void 资金事故路径必须被拒绝() {
        assertThrows(IllegalTransitionException.class,
                () -> TaskState.check(TaskState.PENDING_APPROVAL, TaskState.DONE));
        assertThrows(IllegalTransitionException.class,
                () -> TaskState.check(TaskState.COLLECTING, TaskState.EXECUTING));
    }

    @Test
    void 终态不可流转() {
        assertThrows(IllegalTransitionException.class,
                () -> TaskState.check(TaskState.DONE, TaskState.COLLECTING));
        assertThrows(IllegalTransitionException.class,
                () -> TaskState.check(TaskState.REJECTED, TaskState.DECIDING));
    }

    @Test
    void 分支路径合法() {
        assertDoesNotThrow(() -> {
            TaskState.check(TaskState.COLLECTING, TaskState.MANUAL);
            TaskState.check(TaskState.DECIDING, TaskState.REJECTED);
            TaskState.check(TaskState.EXECUTING, TaskState.MANUAL);
            TaskState.check(TaskState.PENDING_APPROVAL, TaskState.MANUAL);   // 客服驳回建议 → 线下
        });
    }

    @Test
    void 终态与自反穷举() {
        // 12/7 补：取代“挑代表”的写法——三个终态对全部 8 个状态的一切流转都必须被拒绝
        for (TaskState terminal : new TaskState[]{TaskState.DONE, TaskState.REJECTED, TaskState.MANUAL}) {
            for (TaskState to : TaskState.values()) {
                assertThrows(IllegalTransitionException.class,
                        () -> TaskState.check(terminal, to),
                        "终态 " + terminal + " -> " + to + " 应被拒绝");
            }
        }
        // 非终态的“原地踏步”同样非法：ALLOWED 里没有任何状态把自身列为合法去向
        for (TaskState s : TaskState.values()) {
            if (s == TaskState.DONE || s == TaskState.REJECTED || s == TaskState.MANUAL) continue;
            assertThrows(IllegalTransitionException.class,
                    () -> TaskState.check(s, s), s + " -> 自身应被拒绝");
        }
    }
}