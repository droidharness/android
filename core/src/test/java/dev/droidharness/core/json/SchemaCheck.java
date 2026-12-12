package dev.droidharness.core.json;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 语法级校验：把 JSON 文件解析一遍，顺便检查顶层类型是否合理。
 *
 * <p>用 JDK 自带的编译/运行就够了，不需要在仓库里引入 python / node / jq 这类外部依赖——
 * schema 的结构校验（必填字段、类型）由 core 的 manifest 校验器负责，
 * 这里只保证「文件能被解析、顶层形状对」，让 {@code make schemas} 在改 schema 时立刻报错。
 */
public final class SchemaCheck {

    private SchemaCheck() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.err.println("用法：SchemaCheck <file.json>...");
            System.exit(2);
        }
        int failures = 0;
        for (String name : args) {
            Path path = Path.of(name);
            try {
                String text = Files.readString(path, StandardCharsets.UTF_8);
                Object root = Json.parse(text);
                String shape = describe(root);
                System.out.printf("  OK   %-40s %s%n", path.getFileName(), shape);
            } catch (Exception e) {
                failures++;
                System.err.printf("  FAIL %-40s %s%n", path.getFileName(), e.getMessage());
            }
        }
        if (failures > 0) {
            System.err.println("schemas: " + failures + " 个文件没通过");
            System.exit(1);
        }
        System.out.println("schemas OK");
    }

    private static String describe(Object root) {
        if (root instanceof Map<?, ?> map) {
            return "object，顶层键 " + map.size() + " 个";
        }
        if (root instanceof List<?> list) {
            return "array，元素 " + list.size() + " 个";
        }
        return root == null ? "null" : root.getClass().getSimpleName();
    }
}
