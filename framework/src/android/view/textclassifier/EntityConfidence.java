package android.view.textclassifier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Entity types with confidence scores, ordered from highest to lowest score. */
final class EntityConfidence {
    private final Map<String, Float> mScores;
    private final List<String> mSorted;

    EntityConfidence(Map<String, Float> scores) {
        mScores = new HashMap<>(scores);
        mSorted = new ArrayList<>(mScores.keySet());
        mSorted.sort((a, b) -> Float.compare(mScores.get(b), mScores.get(a)));
    }

    int getEntityCount() {
        return mSorted.size();
    }

    /** The entity at {@code index} in score order; IndexOutOfBoundsException past the end. */
    String getEntity(int index) {
        return mSorted.get(index);
    }

    /** The entity's score, 0 when absent. */
    float getConfidenceScore(String entity) {
        Float score = mScores.get(entity);
        return score == null ? 0 : score;
    }

    List<String> getEntities() {
        return Collections.unmodifiableList(mSorted);
    }

    @Override
    public String toString() {
        return mScores.toString();
    }
}
