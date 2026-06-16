import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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

            // Split the input into command and arguments by spaces
            String[] splitInput = input.split(" ");
            String command = splitInput[0];

            // Handle the "exit" builtin
            if (command.equals("exit")) {
                break;
            } 
            // Handle the "echo" builtin
            else if (command.equals("echo")) {
                System.out.println(input.substring(5));
            } 
            // Handle the "pwd" builtin
            else if (command.equals("pwd")) {
                String currentDir = System.getProperty("user.dir");
                System.out.println(currentDir);
            }
            // Handle the "cd" builtin
            else if (command.equals("cd")) {
                if (splitInput.length > 1) {
                    String path = splitInput[1];
                    File targetDir;

                    // Handle the ~ character for home directory
                    if (path.equals("~")) {
                        String homeDir = System.getenv("HOME");
                        if (homeDir != null) {
                            targetDir = new File(homeDir);
                        } else {
                            System.out.println("cd: HOME not set");
                            continue;
                        }
                    } else {
                        targetDir = new File(path);
                        // If the path is relative, resolve it against the current working directory
                        if (!targetDir.isAbsolute()) {
                            targetDir = new File(System.getProperty("user.dir"), path);
                        }
                    }
                    
                    // Verify if the directory exists and is a valid directory
                    if (targetDir.exists() && targetDir.isDirectory()) {
                        System.setProperty("user.dir", targetDir.getCanonicalPath());
                    } else {
                        System.out.println("cd: " + path + ": No such file or directory");
                    }
                }
            }
            // Handle the "type" builtin
            else if (command.equals("type")) {
                String commandToCheck = input.substring(5).trim();
                
                if (commandToCheck.equals("echo") || commandToCheck.equals("exit") || 
                    commandToCheck.equals("type") || commandToCheck.equals("pwd") || 
                    commandToCheck.equals("cd")) {
                    System.out.println(commandToCheck + " is a shell builtin");
                } else {
                    String executablePath = findInPath(commandToCheck);
                    if (executablePath != null) {
                        System.out.println(commandToCheck + " is " + executablePath);
                    } else {
                        System.out.println(commandToCheck + ": not found");
                    }
                }
            } 
            // Handle running external programs
            else {
                String executablePath = findInPath(command);
                if (executablePath != null) {
                    List<String> commandList = new ArrayList<>();
                    commandList.add(command); 
                    commandList.addAll(Arrays.asList(splitInput).subList(1, splitInput.length));

                    ProcessBuilder pb = new ProcessBuilder(commandList);
                    pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                    pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                    
                    Process process = pb.start();
                    process.waitFor();
                } else {
                    System.out.println(input + ": command not found");
                }
            }
        }
    }

    // Helper method to find an executable in the PATH directories
    private static String findInPath(String command) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            String[] directories = pathEnv.split(File.pathSeparator);
            for (String dir : directories) {
                File file = new File(dir, command);
                if (file.exists() && file.canExecute()) {
                    return file.getAbsolutePath();
                }
            }
        }
        return null;
    }
}