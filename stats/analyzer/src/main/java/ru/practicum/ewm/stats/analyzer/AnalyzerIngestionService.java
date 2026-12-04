package ru.practicum.ewm.stats.analyzer;

import org.springframework.stereotype.Service;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;
import ru.practicum.stats.common.ActionWeights;

@Service
public class AnalyzerIngestionService {
    private final AnalyzerRepository repository;

    public AnalyzerIngestionService(AnalyzerRepository repository) {
        this.repository = repository;
    }

    public void saveAction(UserActionAvro action) {
        if (action == null || action.getActionType() == null) {
            throw new IllegalArgumentException("An action and its action type are required");
        }
        double weight = ActionWeights.weight(action.getActionType());
        AnalyzerValidation.validateInteraction(action.getUserId(), action.getEventId(), weight, action.getTimestamp());
        repository.saveInteraction(action.getUserId(), action.getEventId(), weight, action.getTimestamp());
    }

    public void saveSimilarity(EventSimilarityAvro similarity, long sourceOffset) {
        if (similarity == null) {
            throw new IllegalArgumentException("A similarity is required");
        }
        AnalyzerValidation.validateSimilarity(similarity.getEventA(), similarity.getEventB(), similarity.getScore(),
                similarity.getTimestamp(), sourceOffset);
        repository.saveSimilarity(similarity.getEventA(), similarity.getEventB(), similarity.getScore(),
                similarity.getTimestamp(), sourceOffset);
    }
}
