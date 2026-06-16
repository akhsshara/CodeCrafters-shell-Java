import java.util.Scanner;

public class Main {
    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        while (true) {
            System.out.print("$ ");
            String input = scanner.nextLine();

            if (input.trim().isEmpty()) {
                continue;
            }

            // Check if the command is "exit"
            if (input.equals("exit")) {
                break;
            } 
            // Check if the command starts with "echo "
            else if (input.startsWith("echo ")) {
                // Print everything after "echo "
                System.out.println(input.substring(5));
            } 
            // Handle invalid commands
            else {
                System.out.println(input + ": command not found");
            }
        }
    }
}