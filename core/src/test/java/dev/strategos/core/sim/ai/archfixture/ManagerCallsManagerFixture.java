package dev.strategos.core.sim.ai.archfixture;

import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiModule;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.CommandSink;

/** Two modules, the second calling the first: MANAGERS_TALK_THROUGH_THE_BOARD must flag it. */
public final class ManagerCallsManagerFixture {
    private ManagerCallsManagerFixture() {}

    /** A module another one reads. */
    public static final class Publisher implements AiModule {
        public static boolean fact() {
            return true;
        }

        @Override
        public void think(AiView view, AiBudget budget, CommandSink sink) {}
    }

    /** A module that reads the other's fact directly, not through the board. */
    public static final class Reader implements AiModule {
        @Override
        public void think(AiView view, AiBudget budget, CommandSink sink) {
            if (Publisher.fact()) {
                budget.spend(1);
            }
        }
    }

    /** A module whose nested, non-module class reads another module's fact: still that module, so flagged. */
    public static final class NestedReader implements AiModule {
        @Override
        public void think(AiView view, AiBudget budget, CommandSink sink) {
            if (Part.read()) {
                budget.spend(1);
            }
        }

        /** A part of the manager that is not a module itself. */
        public record Part() {
            static boolean read() {
                return Publisher.fact();
            }
        }
    }

    /** A helper outside every manager that calls into one: MANAGERS_ARE_NOT_CALLED_BACK must flag it. */
    public static final class HelperCallsManager {
        private HelperCallsManager() {}

        public static boolean read() {
            return Publisher.fact();
        }
    }

    /** A module with a helper of its own: allowed, it is one manager. */
    public static final class Alone implements AiModule {
        @Override
        public void think(AiView view, AiBudget budget, CommandSink sink) {
            new Helper().run(budget);
            Runnable again = new Runnable() {
                @Override
                public void run() {
                    budget.spend(1);
                }
            };
            again.run();
        }

        /** A nested helper of the same manager. */
        public static final class Helper implements AiModule {
            public void run(AiBudget budget) {
                budget.spend(1);
            }

            @Override
            public void think(AiView view, AiBudget budget, CommandSink sink) {}
        }
    }
}
