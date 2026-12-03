package dev.betterclient.scratcher.test

import dev.betterclient.scratcher.compileAndRun
import kotlin.test.Test

class FoundBugs {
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