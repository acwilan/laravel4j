package example.tasks;

import java.io.PrintWriter;
import java.util.function.Function;

/**
 * Reads answers and reports invalid input for interactive commands.
 *
 * @param readLine prompt reader, or {@code null} when interactive input is unavailable
 * @param errors writer for validation messages
 */
record Prompts(Function<String, String> readLine, PrintWriter errors) {
    <T> T required(String value, String label, String question, boolean interactive, Function<String, T> parser) {
        if (value != null) {
            return parser.apply(value);
        }
        if (!interactive || readLine == null) {
            throw new IllegalArgumentException("Missing " + label + ".");
        }
        while (true) {
            String answer = readLine.apply(question);
            if (answer == null) {
                throw new IllegalArgumentException("Input ended before " + label + " was provided.");
            }
            try {
                return parser.apply(answer);
            } catch (IllegalArgumentException exception) {
                errors.println(exception.getMessage());
            }
        }
    }
}
