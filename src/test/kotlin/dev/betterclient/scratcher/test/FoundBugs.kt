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

    @Test
    fun `compatible function types dispatch to the matching captured lambda`() = compileAndRun("""
            import looks::say;

            on GreenFlag {
                int intBase = 10;
                float floatBase = 1.5;
                (int) -> int intLambda = (int x) -> intBase + x;
                (int) -> float floatLambda = (int x) -> floatBase + x;
                say("${'$'}{floatLambda(2)}");
            }
        """.trimIndent()) {
        assertSay("3.5")
    }
}