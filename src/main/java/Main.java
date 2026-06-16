import java.util.Scanner;

public class Main {
    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        // Infinite loop to keep the REPL running
        while (true) {
            // Print the shell prompt
            System.out.print("$ ");

            // Read user input
            String input = scanner.nextLine();

            // Skip empty inputs and prompt again
            if (input.trim().isEmpty()) {
                continue;
            }

            // Print the command not found message
            System.out.println(input + ": command not found");
        }
    }
}