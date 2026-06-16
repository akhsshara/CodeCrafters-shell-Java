import java.io.File;
import java.io.PrintStream;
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

            // Check for stdout redirection (> or 1>)
            String redirectFile = null;
            int redirectIndex = -1;
            for (int i = 0; i < argsList.size(); i++) {
                String arg = argsList.get(i);
                if (arg.equals(">") || arg.equals("1>")) {
                    if (i + 1 < argsList.size()) {
                        redirectFile = argsList.get(i + 1);
                        redirectIndex = i;
                        break;
                    }
                }
            }

            // If redirection is found, slice the arguments to remove the operator and file name
            List<String> commandArgs = argsList;
            if (redirectIndex != -1) {
                commandArgs = new ArrayList<>(argsList.subList(0, redirectIndex));
            }

            if (commandArgs.isEmpty()) {
                continue;
            }

            String command = commandArgs.get(0);

            // Save original stdout to restore it later
            PrintStream originalOut = System.out;
            if (redirectFile != null) {
                File file = new File(redirectFile);
                // Ensure parent directories exist
                if (file.getParentFile() != null) {
                    file.getParentFile().mkdirs();
                }
                PrintStream fileOut = new PrintStream(file);
                System.setOut(fileOut);
            }

            try {
                // Handle the "exit" builtin
                if (command.equals("exit")) {
                    break;
                } 
                // Handle the "echo" builtin
                else if (command.equals("echo")) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 1; i < commandArgs.size(); i++) {
                        sb.append(commandArgs.get(i));
                        if (i < commandArgs.size() - 1) {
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
                    if (commandArgs.size() > 1) {
                        String path = commandArgs.get(1);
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
                    if (commandArgs.size() > 1) {
                        String commandToCheck = commandArgs.get(1);
                        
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
                        ProcessBuilder pb = new ProcessBuilder(commandArgs);
                        
                        // If redirecting, tell ProcessBuilder to pipe output to the file instead of INHERIT
                        if (redirectFile != null) {
                            pb.redirectOutput(new File(redirectFile));
                        } else {
                            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        }
                        pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        
                        Process process = pb.start();
                        process.waitFor();
                    } else {
                        System.out.println(command + ": command not found");
                    }
                }
            } finally {
                // Always restore stdout and close the file stream if opened
                if (redirectFile != null) {
                    System.out.close(); // Fixed typo here
                    System.setOut(originalOut);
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

            if (c == '\\' && !inSingleQuotes && !inDoubleQuotes) {
                if (i + 1 < input.length()) {
                    i++; 
                    currentArg.append(input.charAt(i)); 
                    hasContent = true;
                }
            } 
            else if (c == '\\' && inDoubleQuotes) {
                if (i + 1 < input.length()) {
                    char nextChar = input.charAt(i + 1);
                    if (nextChar == '"' || nextChar == '\\' || nextChar == '$' || nextChar == '`') {
                        currentArg.append(nextChar);
                        i++; 
                    } else {
                        currentArg.append(c); 
                    }
                    hasContent = true;
                } else {
                    currentArg.append(c);
                    hasContent = true;
                }
            }
            else if (c == '\'' && !inDoubleQuotes) {
                inSingleQuotes = !inSingleQuotes;
                hasContent = true; 
            } 
            else if (c == '"' && !inSingleQuotes) {
                inDoubleQuotes = !inDoubleQuotes;
                hasContent = true;
            } 
            else if (c == ' ' && !inSingleQuotes && !inDoubleQuotes) {
                if (currentArg.length() > 0 || hasContent) {
                    list.add(currentArg.toString());
                    currentArg.setLength(0);
                    hasContent = false;
                }
            } 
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