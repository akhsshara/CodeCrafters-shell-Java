import java.io.File;
import java.io.FileOutputStream;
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

            // Check for redirection operators
            String stdoutRedirectFile = null;
            String stderrRedirectFile = null;
            boolean appendStdout = false;
            boolean appendStderr = false;
            int redirectIndex = -1;

            for (int i = 0; i < argsList.size(); i++) {
                String arg = argsList.get(i);
                if (arg.equals(">") || arg.equals("1>")) {
                    if (i + 1 < argsList.size()) {
                        stdoutRedirectFile = argsList.get(i + 1);
                        appendStdout = false;
                        redirectIndex = i;
                        break;
                    }
                } else if (arg.equals(">>") || arg.equals("1>>")) {
                    if (i + 1 < argsList.size()) {
                        stdoutRedirectFile = argsList.get(i + 1);
                        appendStdout = true;
                        redirectIndex = i;
                        break;
                    }
                } else if (arg.equals("2>")) {
                    if (i + 1 < argsList.size()) {
                        stderrRedirectFile = argsList.get(i + 1);
                        appendStderr = false;
                        redirectIndex = i;
                        break;
                    }
                } else if (arg.equals("2>>")) {
                    if (i + 1 < argsList.size()) {
                        stderrRedirectFile = argsList.get(i + 1);
                        appendStderr = true;
                        redirectIndex = i;
                        break;
                    }
                }
            }

            // Slice the arguments to isolate the command and its raw arguments
            List<String> commandArgs = argsList;
            if (redirectIndex != -1) {
                commandArgs = new ArrayList<>(argsList.subList(0, redirectIndex));
            }

            if (commandArgs.isEmpty()) {
                continue;
            }

            String command = commandArgs.get(0);

            // Save original streams to restore them later
            PrintStream originalOut = System.out;
            PrintStream originalErr = System.err;

            // Apply stdout redirection if present
            if (stdoutRedirectFile != null) {
                File file = new File(stdoutRedirectFile);
                if (file.getParentFile() != null) {
                    file.getParentFile().mkdirs();
                }
                System.setOut(new PrintStream(new FileOutputStream(file, appendStdout)));
            }

            // Apply stderr redirection if present
            if (stderrRedirectFile != null) {
                File file = new File(stderrRedirectFile);
                if (file.getParentFile() != null) {
                    file.getParentFile().mkdirs();
                }
                System.setErr(new PrintStream(new FileOutputStream(file, appendStderr)));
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
                                System.err.println("cd: HOME not set");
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
                            System.err.println("cd: " + path + ": No such file or directory");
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
                                System.err.println(commandToCheck + ": not found");
                            }
                        }
                    }
                } 
                // Handle running external programs
                else {
                    String executablePath = findInPath(command);
                    if (executablePath != null) {
                        ProcessBuilder pb = new ProcessBuilder(commandArgs);
                        
                        // Handle standard output destination for the child process
                        if (stdoutRedirectFile != null) {
                            if (appendStdout) {
                                pb.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(stdoutRedirectFile)));
                            } else {
                                pb.redirectOutput(new File(stdoutRedirectFile));
                            }
                        } else {
                            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        }

                        // Handle standard error destination for the child process
                        if (stderrRedirectFile != null) {
                            if (appendStderr) {
                                pb.redirectError(ProcessBuilder.Redirect.appendTo(new File(stderrRedirectFile)));
                            } else {
                                pb.redirectError(new File(stderrRedirectFile));
                            }
                        } else {
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        }
                        
                        Process process = pb.start();
                        process.waitFor();
                    } else {
                        System.err.println(command + ": command not found");
                    }
                }
            } finally {
                // Restore streams and release file hooks smoothly
                if (stdoutRedirectFile != null) {
                    System.out.close();
                    System.setOut(originalOut);
                }
                if (stderrRedirectFile != null) {
                    System.err.close();
                    System.setErr(originalErr);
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