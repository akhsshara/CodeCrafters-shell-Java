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
                System.out.println(input.substring(5));
            } 
            // Check if the command starts with "type "
            else if (input.startsWith("type ")) {
                String commandToCheck = input.substring(5).trim();
                
                // For this stage, handle echo, exit, and type builtins
                if (commandToCheck.equals("echo") || commandToCheck.equals("exit") || commandToCheck.equals("type")) {
                    System.out.println(commandToCheck + " is a shell builtin");
                } else {
                    System.out.println(commandToCheck + ": not found");
                }
            } 
            // Handle invalid commands
            else {
                System.out.println(input + ": command not found");
            }
        }
    }
}