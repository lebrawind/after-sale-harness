package com.harness.web;

import com.harness.eval.EvalService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.file.Files;
import java.nio.file.Path;

@RestController
public class EvalController {

    private final EvalService evalService;

    public EvalController(EvalService evalService) { this.evalService = evalService; }

    @PostMapping("/eval/run")
    public String run(@RequestParam(defaultValue = "1") int rounds) throws Exception {
        String report = evalService.run(rounds);
        Files.writeString(Path.of("eval-report.md"), report);
        return "评测完成：20 案例 × " + rounds + " 轮，报告已写入 eval-report.md";
    }
}