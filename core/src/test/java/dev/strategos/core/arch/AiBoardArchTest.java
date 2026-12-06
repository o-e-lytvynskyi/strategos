package dev.strategos.core.arch;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition;
import dev.strategos.core.sim.ai.AiMemory;
import dev.strategos.core.sim.ai.AiModule;
import dev.strategos.core.sim.ai.StrategyScript;
import dev.strategos.core.sim.ai.archfixture.ManagerCallsManagerFixture;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.manager.Managers;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * AI-10.2 (M11 §0.3, ADR-0033): a computer player's manager, a class implementing {@code AiModule}, never depends on
 * another manager; what it needs of one it reads from the blackboard. A class belongs to the outermost manager that
 * encloses it, so a manager's nested, inner and anonymous classes are part of it and bound by the same rule. Checked
 * per class, so it holds whatever package a manager sits in. The reverse holds too: nothing in the AI outside the
 * managers (the board, the shared helpers, the player) depends on a manager, except the {@code Managers} factory.
 */
class AiBoardArchTest {
    private static final JavaClasses CORE = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.strategos.core");

    static final ArchRule MANAGERS_TALK_THROUGH_THE_BOARD = ArchRuleDefinition.classes()
            .that(belongToAManager())
            .should(notDependOnAnotherManager())
            .because("managers share facts through the blackboard, never by calling one another (AI-10.2)");

    static final ArchRule MANAGERS_ARE_NOT_CALLED_BACK = ArchRuleDefinition.classes()
            .that()
            .resideInAPackage("dev.strategos.core.sim.ai..")
            .and(DescribedPredicate.not(belongToAManager()))
            .and()
            .doNotHaveSimpleName("Managers")
            .should(notDependOnAnotherManager())
            .because(
                    "a board helper or shared helper calling a manager would be a manager reached through it (AI-10.2)");

    @Test
    void managersTalkThroughTheBoard() {
        MANAGERS_TALK_THROUGH_THE_BOARD.check(CORE);
    }

    @Test
    void nothingOutsideTheManagersCallsOne() {
        MANAGERS_ARE_NOT_CALLED_BACK.check(CORE);
    }

    @Test
    void theSixManagersOfTheManagerPackageAreSeen() {
        long managers = CORE.stream()
                .filter(c -> c.getPackageName().equals("dev.strategos.core.sim.ai.manager"))
                .filter(c -> c.getEnclosingClass().isEmpty())
                .filter(c -> c.isAssignableTo(AiModule.class))
                .count();
        assertTrue(managers == 6, managers + " managers implement AiModule in sim.ai.manager, not 6");
    }

    @Test
    void theFactoryMakesTenModulesTheTreasurysRequesters() {
        StrategyScript script = StrategyScript.parse("{ \"maxWorkers\": 0, \"ratio\": {}, \"build\": [],"
                + " \"soldierQueue\": 0, \"attack\": { \"first\": 100000, \"every\": 600, \"min\": 1,"
                + " \"muster\": 24, \"announce\": 30 }, \"sites\": [] }");
        AiMemory memory = new AiMemory();
        assertTrue(
                Managers.create(script, memory, 0, new Blackboard(script, memory))
                                .size()
                        == 10,
                "the factory no longer makes ten modules");
    }

    @Test
    void theBaseManagerIsAManagerTheRuleBinds() {
        long base = CORE.stream()
                .filter(c -> c.getPackageName().equals("dev.strategos.core.sim.ai.base"))
                .filter(c -> c.getEnclosingClass().isEmpty())
                .filter(c -> c.isAssignableTo(AiModule.class))
                .count();
        assertTrue(base == 1, "BaseManager is not seen as a manager in sim.ai.base");
    }

    @Test
    void theDefenceManagerIsAManagerTheRuleBinds() {
        long defence = CORE.stream()
                .filter(c -> c.getPackageName().equals("dev.strategos.core.sim.ai.defence"))
                .filter(c -> c.getEnclosingClass().isEmpty())
                .filter(c -> c.isAssignableTo(AiModule.class))
                .count();
        assertTrue(defence == 1, "DefenceManager is not seen as a manager in sim.ai.defence");
    }

    @Test
    void theAttackManagerIsAManagerTheRuleBinds() {
        long attack = CORE.stream()
                .filter(c -> c.getPackageName().equals("dev.strategos.core.sim.ai.attack"))
                .filter(c -> c.getEnclosingClass().isEmpty())
                .filter(c -> c.isAssignableTo(AiModule.class))
                .count();
        assertTrue(attack == 1, "AttackManager is not seen as a manager in sim.ai.attack");
    }

    @Test
    void headquartersIsAManagerTheRuleBinds() {
        long hq = CORE.stream()
                .filter(c -> c.getPackageName().equals("dev.strategos.core.sim.ai.hq"))
                .filter(c -> c.getEnclosingClass().isEmpty())
                .filter(c -> c.isAssignableTo(AiModule.class))
                .count();
        assertTrue(hq == 1, "Headquarters is not seen as a manager in sim.ai.hq");
    }

    @Test
    void theRuleSeesAManagerReadingAnother() {
        JavaClasses fixtures = new ClassFileImporter()
                .importClasses(
                        ManagerCallsManagerFixture.Publisher.class,
                        ManagerCallsManagerFixture.Reader.class,
                        ManagerCallsManagerFixture.class);
        assertTrue(
                MANAGERS_TALK_THROUGH_THE_BOARD.evaluate(fixtures).hasViolation(),
                "the rule no longer flags a manager that calls another");
    }

    @Test
    void theRuleSeesAManagersNestedPartReadingAnother() {
        JavaClasses fixtures = new ClassFileImporter()
                .importClasses(
                        ManagerCallsManagerFixture.Publisher.class,
                        ManagerCallsManagerFixture.NestedReader.class,
                        ManagerCallsManagerFixture.NestedReader.Part.class);
        assertTrue(
                MANAGERS_TALK_THROUGH_THE_BOARD.evaluate(fixtures).hasViolation(),
                "the rule no longer flags a manager's nested part that calls another manager");
    }

    @Test
    void theRuleSeesAHelperCallingAManager() {
        JavaClasses fixtures = new ClassFileImporter()
                .importClasses(
                        ManagerCallsManagerFixture.Publisher.class,
                        ManagerCallsManagerFixture.HelperCallsManager.class);
        assertTrue(
                MANAGERS_ARE_NOT_CALLED_BACK.evaluate(fixtures).hasViolation(),
                "the rule no longer flags a helper that calls a manager");
    }

    @Test
    void aManagersOwnHelpersAreNotAnotherManager() {
        JavaClasses alone = new ClassFileImporter()
                .importClasses(ManagerCallsManagerFixture.Alone.class, ManagerCallsManagerFixture.Alone.Helper.class);
        assertFalse(MANAGERS_TALK_THROUGH_THE_BOARD.evaluate(alone).hasViolation());
    }

    private static DescribedPredicate<JavaClass> belongToAManager() {
        return new DescribedPredicate<>("belong to a manager") {
            @Override
            public boolean test(JavaClass c) {
                return managerOf(c) != null;
            }
        };
    }

    private static ArchCondition<JavaClass> notDependOnAnotherManager() {
        return new ArchCondition<>("not depend on another manager") {
            @Override
            public void check(JavaClass c, ConditionEvents events) {
                JavaClass own = managerOf(c);
                for (Dependency d : c.getDirectDependenciesFromSelf()) {
                    JavaClass target = managerOf(d.getTargetClass());
                    if (target != null && !target.equals(own)) {
                        events.add(SimpleConditionEvent.violated(c, d.getDescription()));
                    }
                }
            }
        };
    }

    /** The outermost class implementing {@code AiModule} that is {@code c} or encloses it; null when none does. */
    private static @Nullable JavaClass managerOf(JavaClass c) {
        JavaClass manager = null;
        for (JavaClass k = c; k != null; k = k.getEnclosingClass().orElse(null)) {
            if (k.isAssignableTo(AiModule.class) && !k.isEquivalentTo(AiModule.class)) {
                manager = k;
            }
        }
        return manager;
    }
}
