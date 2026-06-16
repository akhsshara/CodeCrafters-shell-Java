import java.io.File;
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
                
                // 1. Check if it is a builtin command
                if (commandToCheck.equals("echo") || commandToCheck.equals("exit") || commandToCheck.equals("type")) {
                    System.out.println(commandToCheck + " is a shell builtin");
                } else {
                    // 2. Search for the executable in the PATH directories
                    String pathEnv = System.getenv("PATH");
                    String foundPath = null;

                    if (pathEnv != null) {
                        // Split PATH using the OS-specific separator (':' on Linux/macOS, ';' on Windows)
                        String[] directories = pathEnv.split(File.pathSeparator);
                        for (String dir : directories) {
                            File file = new File(dir, commandToCheck);
                            // Check if file exists and has execute permissions
                            if (file.exists() && file.canExecute()) {
                                foundPath = file.getAbsolutePath();
                                break;
                            }
                        }
                    }

                    if (foundPath != null) {
                        System.out.println(commandToCheck + " is " + foundPath);
                    } else {
                        System.out.println(commandToCheck + ": not found");
                    }
                }
            } 
            // Handle invalid commands
            else {
                System.out.println(input + ": command not found");
            }
        }
    }
}