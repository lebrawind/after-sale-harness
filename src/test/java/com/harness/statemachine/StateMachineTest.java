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
}
