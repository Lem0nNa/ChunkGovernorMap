package dev.cgmap;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

final class ReplyFields {
    private static final Pattern FIELD = Pattern.compile(
            "^([\\p{L}][\\p{L}0-9 _/-]{0,20})[:：=]\\s*(.+)$");
    private static final Pattern SUMMARY = Pattern.compile(
            "^(配额|成本|归属|统计|总计|合计|每区块|占比|准入|口径|成员数|成员|区块|速度|组占用|队伍额度)\\s+(.+)$");
    private static final Pattern GROUP_STATUS = Pattern.compile(
            "^(\\S+) \\[[^\\]]+\\] (\\S+)(?: 自动)? 区块=(\\d+)/([\\d]+|不限) 速度=(\\d+)%.*$");
    private static final Pattern COUNTS = Pattern.compile(
            "^组\\s+(\\d+)\\s+区块\\s+(\\d+)\\s+成员\\s+(\\d+)\\s+服务器\\s+(.+)$");
    private static final Pattern SERVER = Pattern.compile(
            "^服务器MSPT\\s+([\\d.]+)\\s*ms\\s+预留\\s+(\\d+)\\s*ms\\s+可分配\\s+(\\d+)/已分配\\s+([\\d.]+)\\s*ms$");
    private static final Pattern QUOTA = Pattern.compile(
            "^配额：总 (\\d+) = 池 (\\d+) \\+ 预留 (\\d+)；已分配 ([\\d.]+)/\\d+ms；默认 ([\\d.]+)ms/人$");
    private static final Pattern GROUP = Pattern.compile(
            "^(?:\\d+\\.\\s+)?(\\S+)\\s+(\\d+)区块\\s+(\\d+)%\\s+([\\d.]+)ms.*");
    private static final Pattern RANK_GROUP = Pattern.compile(
            "^\\d+\\.\\s+(\\S+)\\s+([\\d.]+)ms\\s+(\\d+)区块\\s+(\\d+)%.*");
    private static final Pattern RANK_CHUNK = Pattern.compile(
            "^\\d+\\.\\s+(\\S+)\\s+(-?\\d+,-?\\d+)\\s+([\\d.]+)µs.*");
    private static final Pattern RANK_TEAM = Pattern.compile(
            "^\\d+\\.\\s+(.+?)\\s+([\\d.]+)/([\\d.]+)ms.*");
    private static final Pattern NOTE = Pattern.compile("^（([^）]+)）$");

    private ReplyFields() {}

    static boolean isGroupStatus(String line) {
        return GROUP_STATUS.matcher(line).matches();
    }

    static List<List<String>> readReply(String title, List<String> body) {
        List<String> lines = new ArrayList<>(body.size() + 1);
        lines.add(title);
        lines.addAll(body);
        return read(lines);
    }

    static List<List<String>> read(List<String> lines) {
        List<List<String>> rows = new ArrayList<>();
        for (String line : lines) {
            append(rows, line.strip().replaceAll("^===\\s*|\\s*===$", ""));
        }
        return rows;
    }

    private static void append(List<List<String>> rows, String line) {
        if (line.startsWith("我的队伍 ")) {
            rows.add(List.of("当前队伍", line.substring("我的队伍 ".length())));
            return;
        }
        var counts = COUNTS.matcher(line);
        if (counts.matches()) {
            rows.add(List.of("机器组", counts.group(1)));
            rows.add(List.of("区块", counts.group(2)));
            rows.add(List.of("成员", counts.group(3)));
            rows.add(List.of("服务器 MSPT / 预算", counts.group(4)));
            return;
        }
        var server = SERVER.matcher(line);
        if (server.matches()) {
            rows.add(List.of("服务器 MSPT", server.group(1) + " ms"));
            rows.add(List.of("服务器预留", server.group(2) + " ms"));
            rows.add(List.of("可分配额度池", server.group(3) + " ms"));
            rows.add(List.of("已分配额度", server.group(4) + " ms"));
            return;
        }
        var quota = QUOTA.matcher(line);
        if (quota.matches()) {
            rows.add(List.of("服务器总预算", quota.group(1) + " ms"));
            rows.add(List.of("可分配额度池", quota.group(2) + " ms"));
            rows.add(List.of("服务器预留", quota.group(3) + " ms"));
            rows.add(List.of("已分配额度", quota.group(4) + " ms"));
            rows.add(List.of("默认配额", quota.group(5) + " ms/人"));
            return;
        }
        var status = GROUP_STATUS.matcher(line);
        if (status.matches()) {
            rows.add(List.of("维度", status.group(2)));
            rows.add(List.of("区块数", status.group(3)));
            return;
        }
        var group = GROUP.matcher(line);
        if (group.matches()) {
            rows.add(List.of(group.group(1), group.group(4) + " ms/t · " + group.group(2) + " 区块 · " + group.group(3) + "%"));
            return;
        }
        var rankedGroup = RANK_GROUP.matcher(line);
        if (rankedGroup.matches()) {
            rows.add(List.of(rankedGroup.group(1), rankedGroup.group(2) + " ms/t · "
                    + rankedGroup.group(3) + " 区块 · " + rankedGroup.group(4) + "%"));
            return;
        }
        var chunk = RANK_CHUNK.matcher(line);
        if (chunk.matches()) {
            rows.add(List.of(chunk.group(1) + " · " + chunk.group(2), chunk.group(3) + " µs"));
            return;
        }
        var team = RANK_TEAM.matcher(line);
        if (team.matches()) {
            rows.add(List.of(team.group(1), team.group(2) + " / " + team.group(3) + " ms/t"));
            return;
        }
        var field = FIELD.matcher(line);
        if (field.matches() && !field.group(2).startsWith("/cg ")) {
            rows.add(List.of(field.group(1), field.group(2)));
            return;
        }
        var summary = SUMMARY.matcher(line);
        if (summary.matches()) {
            rows.add(List.of(summary.group(1), summary.group(2)));
            return;
        }
        var note = NOTE.matcher(line);
        if (note.matches()) {
            rows.add(List.of("服务端提示", note.group(1)));
        } else if (line.startsWith("✔") || ChatParser.looksLikeRefusal(line)) {
            rows.add(List.of("操作回执", line.replaceFirst("^✔\\s*", "")));
        }
    }

    static String emptyText(List<String> lines) {
        return lines.isEmpty() ? "等待服务端结果" : "此回执没有可识别字段，可打开命令行回执";
    }
}
