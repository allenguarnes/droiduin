package android.icu.text;

public enum DisplayContext {
    CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE, CAPITALIZATION_FOR_MIDDLE_OF_SENTENCE, CAPITALIZATION_FOR_STANDALONE, CAPITALIZATION_FOR_UI_LIST_OR_MENU, CAPITALIZATION_NONE, DIALECT_NAMES, LENGTH_FULL, LENGTH_SHORT, NO_SUBSTITUTE, STANDARD_NAMES, SUBSTITUTE;
    public android.icu.text.DisplayContext.Type type() {
        return switch (this) {
            case STANDARD_NAMES, DIALECT_NAMES -> Type.DIALECT_HANDLING;
            case LENGTH_FULL, LENGTH_SHORT -> Type.DISPLAY_LENGTH;
            case SUBSTITUTE, NO_SUBSTITUTE -> Type.SUBSTITUTE_HANDLING;
            default -> Type.CAPITALIZATION;
        };
    }
    public int value() {
        // ICU4J's values: the position within the type.
        return switch (this) {
            case STANDARD_NAMES, CAPITALIZATION_NONE, LENGTH_FULL, SUBSTITUTE -> 0;
            case DIALECT_NAMES, CAPITALIZATION_FOR_MIDDLE_OF_SENTENCE, LENGTH_SHORT,
                    NO_SUBSTITUTE -> 1;
            case CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE -> 2;
            case CAPITALIZATION_FOR_UI_LIST_OR_MENU -> 3;
            case CAPITALIZATION_FOR_STANDALONE -> 4;
        };
    }
    public enum Type {
        CAPITALIZATION, DIALECT_HANDLING, DISPLAY_LENGTH, SUBSTITUTE_HANDLING;
    }
}
