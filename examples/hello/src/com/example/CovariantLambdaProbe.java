package com.example;

final class CovariantLambdaProbe {
    private CovariantLambdaProbe() {
    }

    static String touch() {
        StandardFactory<ConcreteRecipe> factory = input -> new ConcreteRecipe(input.value());
        return factory.create(new RecipeInput("covariant")).value();
    }

    private record RecipeInput(String value) {
    }

    private static class Recipe {
        private final String value;

        private Recipe(String value) {
            this.value = value;
        }

        String value() {
            return value;
        }
    }

    private static final class ConcreteRecipe extends Recipe {
        private ConcreteRecipe(String value) {
            super(value);
        }
    }

    private interface RecipeFactory<P, R> {
        R create(P input);
    }

    @FunctionalInterface
    private interface StandardFactory<R extends Recipe> extends RecipeFactory<RecipeInput, R> {
        @Override
        R create(RecipeInput input);
    }
}
