from pathlib import Path

source = Path("project/app/src/main/java/com/tridung/shizukuoptimizer/MainActivity.kt")
text = source.read_text(encoding="utf-8")

# Escape the find command's parentheses inside the Kotlin string literal.
text = text.replace(r"\\(", r"\\\\(").replace(r"\\)", r"\\\\)")

old = 'val process = Shizuku.newProcess(arrayOf("sh", "-c", command), null, null)'
new = '''val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
            ).apply { isAccessible = true }
            val process = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process'''
if old not in text:
    raise SystemExit("Expected Shizuku process call was not found")
text = text.replace(old, new)
source.write_text(text, encoding="utf-8")
