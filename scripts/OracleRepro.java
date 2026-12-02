import ru.practicum.tester.aggregation.EventSimilarityCalculator;
import ru.practicum.tester.aggregation.models.Event;
import ru.practicum.tester.aggregation.models.User;
import ru.practicum.tester.config.external.ActionWeightConfig;
import ru.practicum.ewm.stats.avro.ActionTypeAvro;

public class OracleRepro {
    public static void main(String[] args) {
        var oracle = new EventSimilarityCalculator(new ActionWeightConfig(0.8, 1.0, 0.4));
        var alice = new User(1);
        var bob = new User(2);
        var eventA = new Event(10);
        var eventB = new Event(20);
        oracle.updateSimilarities(alice, eventA, ActionTypeAvro.VIEW);
        var initial = oracle.updateSimilarities(alice, eventB, ActionTypeAvro.VIEW);
        double staleScore = initial.getFirst().getScore();
        var update = oracle.updateSimilarities(bob, eventA, ActionTypeAvro.LIKE);
        double fullRecomputation = 0.4 / Math.sqrt((0.4 + 1.0) * 0.4);
        System.out.printf(java.util.Locale.ROOT,
            "Original oracle: u1 views A, u1 views B => score %.15f%n", staleScore);
        System.out.printf("Original oracle: u2 likes A (never interacted with B) => updates %d%n", update.size());
        System.out.printf(java.util.Locale.ROOT,
            "Full recomputation: S_min=.4, S_A=1.4, S_B=.4 => score %.15f%n", fullRecomputation);
        if (update.isEmpty() && Math.abs(staleScore - fullRecomputation) > 0.1) {
            System.out.println("CONFIRMED: original oracle leaves stale A/B similarity after denominator change.");
        } else {
            throw new AssertionError("Expected original-oracle discrepancy was not reproduced");
        }
        var independent = new EventSimilarityCalculator(new ActionWeightConfig(0.8, 1.0, 0.4));
        independent.updateSimilarities(alice, eventA, ActionTypeAvro.VIEW);
        var zero = independent.updateSimilarities(bob, eventB, ActionTypeAvro.VIEW);
        System.out.printf("Separate count difference: disjoint users => oracle outputs %d pairs (math score=0).%n", zero.size());
    }
}
