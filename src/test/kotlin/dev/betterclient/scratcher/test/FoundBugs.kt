package dev.betterclient.scratcher.test

import dev.betterclient.scratcher.compileAndRun
import kotlin.test.Test

class FoundBugs {
    @Test
    fun `capturing closures stored from a loop`() = compileAndRun("""
            import looks::say;
            import list::*;

            on GreenFlag {
                List<(int) -> int> fs = newList();
                repeat(3) { i ->
                    fs.add((int x) -> i + x);
                }
                for (auto f in fs) {
                    say("${'$'}{f(0)}");
                }
            }
        """.trimIndent()) {
        repeat(3) { assertSay("2") }
    }

    @Test
    fun `lambda inside function`() {
        val source = """
            import looks::say;

        on GreenFlag {
            say("${'$'}{test()}");
        }

        warp int test() {
            int out = 0;

            repeat(2) { i ->
                (int) -> void check = (int x) -> {
                if (i + x > 0) {
                    out++;
                }
            };

                repeat(2) { j ->
                    check(j);
                }
            }

            return out;
        }
        """.trimIndent()

        compileAndRun(source) {
            assertSay("3")
        }
    }
}