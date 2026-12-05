package dev.cgmap;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;

final class CommandJournal {
    private static final int LIMIT = 120;
    private static final long MATCH_WINDOW_MS = 12000;
    private static final Pattern CHUNK = Pattern.compile("占用\\s*·\\s*区块\\s*\\[(-?\\d+),\\s*(-?\\d+)]");
    private static final Pattern SPEED = Pattern.compile("^speed (\\S+) = (\\d{1,3})%$");
    private final Deque<Row> rows = new ArrayDeque<>();

    record Row(String command, String scope, long sentAt, String reply) {
        String display() {
            if (command.isEmpty()) {
                return "回执未关联 · " + reply;
            }
            return "/" + command + "  [" + scope + "]  " + (reply.isEmpty() ? "已发送" : reply);
        }
    }

    void sent(String command, String scope, long now) {
        append(new Row(command, scope, now, ""));
    }

    void answer(String title, String scope, long now) {
        String summary = title.lines().findFirst().orElse("").replace("===", "").strip();
        if (summary.isEmpty() || summary.startsWith("{")) {
            return;
        }
        var coords = CHUNK.matcher(summary);
        if (coords.find() && coords.group(1).length() <= 8 && coords.group(2).length() <= 8) {
            String exact = Cg.costChunk(Integer.parseInt(coords.group(1)), Integer.parseInt(coords.group(2)));
            if (attach(scope, now, summary, exact::equals)) {
                return;
            }
        }
        var speed = SPEED.matcher(summary);
        if (speed.matches()) {
            String exact = Cg.speed(speed.group(1), Integer.parseInt(speed.group(2)));
            if (attach(scope, now, summary, exact::equals)) {
                return;
            }
        }
        append(new Row("", scope, now, summary));
    }

    private boolean attach(String scope, long now, String summary, Predicate<String> command) {
        Row match = null;
        for (Row row : rows) {
            if (!row.reply().isEmpty() || !scope.equals(row.scope()) || now - row.sentAt() > MATCH_WINDOW_MS
                    || now < row.sentAt() || !command.test(row.command())) {
                continue;
            }
            if (match != null) {
                return false;
            }
            match = row;
        }
        if (match == null) {
            return false;
        }
        Deque<Row> updated = new ArrayDeque<>();
        for (Row row : rows) {
            updated.addLast(row == match ? new Row(row.command(), scope, row.sentAt(), summary) : row);
        }
        rows.clear();
        rows.addAll(updated);
        return true;
    }

    private void append(Row row) {
        rows.addFirst(row);
        if (rows.size() > LIMIT) {
            rows.removeLast();
        }
    }

    List<Row> snapshot() {
        return List.copyOf(rows);
    }

    void clear() {
        rows.clear();
    }
}
