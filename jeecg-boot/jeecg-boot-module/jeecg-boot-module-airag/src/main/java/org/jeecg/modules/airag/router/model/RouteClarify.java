package org.jeecg.modules.airag.router.model;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 澄清内容：一个问题 + 最多 N 个可点击选项。
 */
@Data
public class RouteClarify {
    private String question;
    private List<ClarifyOption> options = new ArrayList<>();

    public RouteClarify() {
    }

    public RouteClarify(String question, List<ClarifyOption> options) {
        this.question = question;
        if (options != null) {
            this.options = options;
        }
    }
}