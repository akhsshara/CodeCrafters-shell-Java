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

            // Parse the command line supporting quotes and backslashes
            List<String> argsList = parseArguments(input);
            if (argsList.isEmpty()) {
                continue;
            }

            String command = argsList.get(0);

            // Handle the "exit" builtin
            if (command.equals("exit")) {
                break;
            } 
            // Handle the "echo" builtin
            else if (command.equals("echo")) {
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i < argsList.size(); i++) {
                    sb.append(argsList.get(i));
                    if (i < argsList.size() - 1) {
                        sb.append(" ");
                    }
                }
                System.out.println(sb.toString());
            } 
            // Handle the "pwd" builtin
            else if (command.equals("pwd")) {
                String currentDir = System.getProperty("user.dir");
                System.out.println(currentDir);
            }
            // Handle the "cd" builtin
            else if (command.equals("cd")) {
                if (argsList.size() > 1) {
                    String path = argsList.get(1);
                    File targetDir;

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
                        if (!targetDir.isAbsolute()) {
                            targetDir = new File(System.getProperty("user.dir"), path);
                        }
                    }
                    
                    if (targetDir.exists() && targetDir.isDirectory()) {
                        System.setProperty("user.dir", targetDir.getCanonicalPath());
                    } else {
                        System.out.println("cd: " + path + ": No such file or directory");
                    }
                }
            }
            // Handle the "type" builtin
            else if (command.equals("type")) {
                if (argsList.size() > 1) {
                    String commandToCheck = argsList.get(1);
                    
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
            } 
            // Handle running external programs
            else {
                String executablePath = findInPath(command);
                if (executablePath != null) {
                    ProcessBuilder pb = new ProcessBuilder(argsList);
                    pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                    pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                    
                    Process process = pb.start();
                    process.waitFor();
                } else {
                    System.out.println(command + ": command not found");
                }
            }
        }
    }

    // Comprehensive shell parser supporting escaping and quoting states
    private static List<String> parseArguments(String input) {
        List<String> list = new ArrayList<>();
        StringBuilder currentArg = new StringBuilder();
        
        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;
        boolean hasContent = false; 

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            // 1. Handle backslash outside quotes
            if (c == '\\' && !inSingleQuotes && !inDoubleQuotes) {
                if (i + 1 < input.length()) {
                    i++; 
                    currentArg.append(input.charAt(i)); 
                    hasContent = true;
                }
            } 
            // 2. Handle backslash inside double quotes
            else if (c == '\\' && inDoubleQuotes) {
                if (i + 1 < input.length()) {
                    char nextChar = input.charAt(i + 1);
                    // Only escape specific special characters inside double quotes
                    if (nextChar == '"' || nextChar == '\\' || nextChar == '$' || nextChar == '`') {
                        currentArg.append(nextChar);
                        i++; // Skip the escaped character index
                    } else {
                        currentArg.append(c); // Treat backslash literally
                    }
                    hasContent = true;
                } else {
                    currentArg.append(c);
                    hasContent = true;
                }
            }
            // 3. Toggle Single Quotes
            else if (c == '\'' && !inDoubleQuotes) {
                inSingleQuotes = !inSingleQuotes;
                hasContent = true; 
            } 
            // 4. Toggle Double Quotes
            else if (c == '"' && !inSingleQuotes) {
                inDoubleQuotes = !inDoubleQuotes;
                hasContent = true;
            } 
            // 5. Handle spaces separating arguments
            else if (c == ' ' && !inSingleQuotes && !inDoubleQuotes) {
                if (currentArg.length() > 0 || hasContent) {
                    list.add(currentArg.toString());
                    currentArg.setLength(0);
                    hasContent = false;
                }
            } 
            // 6. Append any regular text
            else {
                currentArg.append(c);
                hasContent = true;
            }
        }

        if (currentArg.length() > 0 || hasContent) {
            list.add(currentArg.toString());
        }

        return list;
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