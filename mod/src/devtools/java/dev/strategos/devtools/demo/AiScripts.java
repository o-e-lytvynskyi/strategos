package dev.strategos.devtools.demo;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.function.Consumer;

/**
 * The computer's strategy as the M11 chapters stage it: the shipped skirmish script at Normal, a personality and an
 * opening pinned (their names are the chapter's lines), and the few numbers a minute-long scene shortens, since the
 * real match waits minutes for them. What the computer then does with them is the core's own.
 */
final class AiScripts {
    private AiScripts() {}

    /** The skirmish strategy at Normal with {@code personality} and {@code opening} pinned, then {@code tune}d. */
    static String normal(Stage st, String personality, String opening, Consumer<JsonObject> tune) {
        JsonObject script = JsonParser.parseString(st.skirmishScript("normal", opening, personality))
                .getAsJsonObject();
        tune.accept(script);
        return script.toString();
    }

    /** The match's attack timing: the first wave's earliest tick and the army it needs, as {@code attack} holds them. */
    static void attack(JsonObject script, int first, int min) {
        JsonObject attack = script.getAsJsonObject("attack");
        attack.addProperty("first", first);
        attack.addProperty("min", min);
        if (script.get("openings") instanceof com.google.gson.JsonArray list) {
            list.forEach(o -> {
                if (o.getAsJsonObject().get("attack") instanceof JsonObject a) {
                    a.addProperty("first", first);
                    a.addProperty("min", min);
                }
            });
        }
    }
}
