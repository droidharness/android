package dev.droidharness.app;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import dev.droidharness.core.agent.Transcript;
import dev.droidharness.core.json.Json;

/**
 * 本地会话历史。每条会话一个 json 文件：filesDir/conversations/&lt;id&gt;.json
 *
 * <p>一份会话存两份东西：
 * <ul>
 *   <li><b>items</b>：渲染过的消息块。历史回看不需要重放工具调用，也不需要联网，
 *       按原来的形态铺回去即可。</li>
 *   <li><b>messages</b>：可回放的原始消息序列（{@link Transcript}）。多轮对话要把它
 *       整个送给模型；只存渲染块会导致 tool_calls 与 tool 结果配不上对。</li>
 * </ul>
 */
public final class Conversations {

    public static final String KIND_USER = "user";
    public static final String KIND_ASSISTANT = "assistant";
    public static final String KIND_REASONING = "reasoning";
    /** 工具调用：text 是 ToolBlocks 编码的 JSON，界面上折叠成一行摘要。 */
    public static final String KIND_TOOL = "tool";
    public static final String KIND_LOG = "log";

    private static final Random RANDOM = new Random();

    private Conversations() {
    }

    public static final class Item {
        public final String kind;
        public final String text;

        Item(String kind, String text) {
            this.kind = kind;
            this.text = text;
        }
    }

    public static final class Meta {
        public final String id;
        public final String title;
        public final long updatedAt;

        Meta(String id, String title, long updatedAt) {
            this.id = id;
            this.title = title;
            this.updatedAt = updatedAt;
        }

        public String time() {
            return new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                    .format(new Date(updatedAt));
        }
    }

    public static final class Conversation {
        public final String id;
        public String title = "";
        public long updatedAt;
        public final List<Item> items = new ArrayList<>();
        /** 送给模型的历史。旧会话文件没有这一段，就是空的。 */
        public final Transcript transcript = new Transcript();

        Conversation(String id) {
            this.id = id;
        }

        public synchronized void add(String kind, String text) {
            if (text == null || text.isEmpty()) {
                return;
            }
            items.add(new Item(kind, text));
            updatedAt = System.currentTimeMillis();
        }

        /** 首条用户消息做标题，太长就截断。 */
        public synchronized void ensureTitle() {
            if (!title.isEmpty()) {
                return;
            }
            for (Item it : items) {
                if (KIND_USER.equals(it.kind)) {
                    String t = it.text.replace('\n', ' ').trim();
                    title = t.length() > 18 ? t.substring(0, 18) + "…" : t;
                    return;
                }
            }
        }

        /** 界面线程还在追加时，落盘线程拿快照，避免 ConcurrentModificationException。 */
        synchronized List<Item> snapshot() {
            return new ArrayList<>(items);
        }

        synchronized List<Map<String, Object>> snapshotTranscript() {
            return transcript.snapshot();
        }

        synchronized String snapshotTitle() {
            return title;
        }

        synchronized long snapshotUpdatedAt() {
            return updatedAt;
        }
    }

    public static String newId() {
        return Long.toString(System.currentTimeMillis(), 36)
                + "-" + Integer.toString(RANDOM.nextInt(1296) + 36, 36);
    }

    private static File dir(Context ctx) {
        File d = new File(ctx.getFilesDir(), "conversations");
        if (!d.exists() && !d.mkdirs()) {
            return d;
        }
        return d;
    }

    public static List<Meta> list(Context ctx) {
        File[] files = dir(ctx).listFiles((d, n) -> n.endsWith(".json"));
        List<Meta> out = new ArrayList<>();
        if (files == null) {
            return out;
        }
        for (File f : files) {
            try {
                String json = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                var root = Json.asObject(Json.parse(json));
                String id = Json.asString(root.get("id"));
                String title = root.get("title") instanceof String s ? s : "";
                long at = root.get("updatedAt") instanceof Number n ? n.longValue() : 0;
                out.add(new Meta(id, title, at));
            } catch (IOException | RuntimeException e) {
                // 坏文件跳过，不阻断列表
            }
        }
        out.sort(Comparator.comparingLong((Meta m) -> m.updatedAt).reversed());
        return out;
    }

    public static Conversation load(Context ctx, String id) {
        Conversation conv = new Conversation(id);
        File f = new File(dir(ctx), id + ".json");
        if (!f.isFile()) {
            return conv;
        }
        try {
            String json = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            var root = Json.asObject(Json.parse(json));
            conv.title = root.get("title") instanceof String s ? s : "";
            conv.updatedAt = root.get("updatedAt") instanceof Number n ? n.longValue() : 0;
            for (Object o : Json.asArray(root.get("items"))) {
                var item = Json.asObject(o);
                String kind = item.get("kind") instanceof String s ? s : KIND_LOG;
                String text = item.get("text") instanceof String s ? s : "";
                conv.items.add(new Item(kind, text));
            }
            Object replay = root.get("messages");
            if (replay instanceof List<?> list) {
                conv.transcript.restore(list);
            }
        } catch (IOException | RuntimeException e) {
            // 读不出来就当空会话
        }
        return conv;
    }

    /** 落盘串行化：同一会话的多次保存不能交错，也不能和界面线程抢 items。 */
    private static final java.util.concurrent.ExecutorService IO =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "conv-io");
                t.setDaemon(true);
                return t;
            });

    public static void saveAsync(Context ctx, Conversation conv) {
        saveAsync(ctx, conv, null);
    }

    /**
     * 落盘完成后再执行 {@code onDone}（在 IO 线程上）。
     * 界面要「文件确实写好了」之后再刷新历史列表，否则会读到旧内容。
     */
    public static void saveAsync(Context ctx, Conversation conv, Runnable onDone) {
        if (conv == null) {
            if (onDone != null) {
                onDone.run();
            }
            return;
        }
        Context app = ctx.getApplicationContext() == null ? ctx : ctx.getApplicationContext();
        IO.execute(() -> {
            save(app, conv);
            if (onDone != null) {
                onDone.run();
            }
        });
    }

    public static void save(Context ctx, Conversation conv) {
        conv.ensureTitle();
        List<Object> items = new ArrayList<>();
        for (Item it : conv.snapshot()) {
            items.add(Json.obj("kind", it.kind, "text", it.text));
        }
        List<Object> replay = new ArrayList<>(conv.snapshotTranscript());
        String json = Json.write(Json.obj(
                "id", conv.id,
                "title", conv.snapshotTitle(),
                "updatedAt", conv.snapshotUpdatedAt(),
                "items", items,
                "messages", replay));
        File f = new File(dir(ctx), conv.id + ".json");
        try {
            Files.write(f.toPath(), json.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // 落盘失败不阻断对话
        }
    }

    public static void delete(Context ctx, String id) {
        File f = new File(dir(ctx), id + ".json");
        if (f.isFile() && !f.delete()) {
            // 删不掉就算了，下次列表还在
        }
    }

    /** 手动改名：直接改 json 里的 title，不动 items。 */
    public static void rename(Context ctx, String id, String title) {
        Conversation conv = load(ctx, id);
        conv.title = title == null ? "" : title.trim();
        save(ctx, conv);
    }
}
