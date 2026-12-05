package tw.com.tymbackend.module.people.service;

import java.util.List;

/** 批次同步有不合法的列：整批都不會寫入，problems 逐列說明原因（列號從 1 開始，與試算表資料列一致）。 */
public class RelationshipSyncException extends RuntimeException {

    private final List<String> problems;

    public RelationshipSyncException(List<String> problems) {
        super(problems.size() + " invalid relationship row(s)");
        this.problems = List.copyOf(problems);
    }

    public List<String> problems() {
        return problems;
    }
}
