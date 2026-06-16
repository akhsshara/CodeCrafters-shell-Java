import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

public class Main {
    // Map to store registered custom autocomplete scripts (Command -> Script Path)
    private static final Map<String, String> customCompleters = new HashMap<>();

    public static void main(String[] args) throws Exception {
        // List of builtins available for autocompletion
        List<String> builtins = Arrays.asList("echo", "exit", "pwd", "cd", "type", "complete");

        // Set the terminal to raw mode to read characters instantly without waiting for Enter
        setTerminalRawMode();

        InputStream in = System.in;
        StringBuilder currentLine = new StringBuilder();
        
        // Track consecutive tab presses
        int tabCount = 0;

        while (true) {
            System.out.print("$ " + currentLine.toString());
            System.out.flush();

            while (true) {
                int readByte = in.read();
                if (readByte == -1) {
                    break;
                }

                char c = (char) readByte;

                // Handle Enter key (Newline)
                if (c == '\n' || c == '\r') {
                    System.out.print("\r\n");
                    tabCount = 0; // Reset tab tracking
                    break;
                }
                // Handle Tab key (Autocompletion / File Completion / Programmable Completion)
                else if (c == '\t') {
                    tabCount++;
                    String currentInput = currentLine.toString();
                    
                    if (currentInput.isEmpty()) {
                        System.out.print("\u0007");
                        System.out.flush();
                        tabCount = 0;
                        continue;
                    }

                    // --- SCENARIO A: Command Name Autocompletion (First Token, no spaces) ---
                    if (!currentInput.contains(" ")) {
                        TreeSet<String> candidates = new TreeSet<>();
                        
                        for (String builtin : builtins) {
                            if (builtin.startsWith(currentInput)) {
                                candidates.add(builtin);
                            }
                        }
                        
                        String pathEnv = System.getenv("PATH");
                        if (pathEnv != null) {
                            String[] directories = pathEnv.split(File.pathSeparator);
                            for (String dir : directories) {
                                File folder = new File(dir);
                                if (folder.exists() && folder.isDirectory()) {
                                    File[] files = folder.listFiles();
                                    if (files != null) {
                                        for (File file : files) {
                                            if (file.isFile() && file.canExecute() && file.getName().startsWith(currentInput)) {
                                                candidates.add(file.getName());
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (!candidates.isEmpty()) {
                            if (candidates.size() == 1) {
                                String completed = candidates.first();
                                String remainder = completed.substring(currentInput.length()) + " ";
                                currentLine.append(remainder);
                                System.out.print(remainder);
                                System.out.flush();
                                tabCount = 0; 
                            } else {
                                String longestPrefix = findLongestCommonPrefix(new ArrayList<>(candidates));
                                if (longestPrefix.length() > currentInput.length()) {
                                    String remainder = longestPrefix.substring(currentInput.length());
                                    currentLine.append(remainder);
                                    System.out.print(remainder);
                                    System.out.flush();
                                    tabCount = 0; 
                                } else {
                                    if (tabCount == 1) {
                                        System.out.print("\u0007");
                                        System.out.flush();
                                    } else if (tabCount >= 2) {
                                        System.out.print("\r\n");
                                        StringBuilder optionsBuilder = new StringBuilder();
                                        for (String candidate : candidates) {
                                            optionsBuilder.append(candidate).append("  ");
                                        }
                                        System.out.println(optionsBuilder.toString().trim());
                                        System.out.print("$ " + currentLine.toString());
                                        System.out.flush();
                                        tabCount = 0; 
                                    }
                                }
                            }
                        } else {
                            System.out.print("\u0007");
                            System.out.flush();
                            tabCount = 0;
                        }
                    } 
                    // --- SCENARIO B: Argument Autocompletion (Check for Custom Completers first) ---
                    else {
                        List<String> parsedTokens = parseArguments(currentInput);
                        String baseCommand = parsedTokens.isEmpty() ? "" : parsedTokens.get(0);
                        
                        int lastSpaceIdx = currentInput.lastIndexOf(' ');
                        String filePrefix = currentInput.substring(lastSpaceIdx + 1);

                        TreeSet<String> fileCandidates = new TreeSet<>();
                        boolean isCustomCompleter = false;

                        // Support basic flag suggestions for the "complete" command itself safely
                        if (baseCommand.equals("complete") && filePrefix.startsWith("-") && parsedTokens.size() <= 2) {
                            if ("-c".startsWith(filePrefix)) fileCandidates.add("-c");
                            if ("-C".startsWith(filePrefix)) fileCandidates.add("-C");
                            if ("-p".startsWith(filePrefix)) fileCandidates.add("-p");
                            if ("-r".startsWith(filePrefix)) fileCandidates.add("-r");
                        }

                        // Determine the targeted command name context for custom autocomplete triggers
                        String targetContextCommand = baseCommand;

                        // Check if a programmable completion script is registered for this command context
                        if (fileCandidates.isEmpty() && customCompleters.containsKey(targetContextCommand)) {
                            isCustomCompleter = true;
                            String completerScript = customCompleters.get(targetContextCommand);
                            
                            String currentWord = filePrefix;
                            String precedingWord = "";
                            
                            if (parsedTokens.size() >= 2) {
                                if (currentInput.endsWith(" ")) {
                                    precedingWord = parsedTokens.get(parsedTokens.size() - 1);
                                } else {
                                    if (parsedTokens.size() >= 3) {
                                        precedingWord = parsedTokens.get(parsedTokens.size() - 2);
                                    } else {
                                        precedingWord = baseCommand;
                                    }
                                }
                            }

                            try {
                                ProcessBuilder pb = new ProcessBuilder(completerScript, targetContextCommand, currentWord, precedingWord);
                                
                                Map<String, String> env = pb.environment();
                                env.put("COMP_LINE", currentInput);
                                env.put("COMP_POINT", String.valueOf(currentInput.length()));
                                
                                Process process = pb.start();
                                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                                    String line;
                                    while ((line = reader.readLine()) != null) {
                                        if (!line.trim().isEmpty()) {
                                            fileCandidates.add(line.trim());
                                        }
                                    }
                                }
                                process.waitFor();
                            } catch (Exception e) {
                                // Fallback safely if script execution fails
                            }
                        }

                        File targetDir = null;
                        // Fallback to local file discovery if no custom completer handles it
                        if (fileCandidates.isEmpty() && !isCustomCompleter) {
                            String pathPrefix = "";
                            if (filePrefix.contains("/")) {
                                int lastSlashIdx = filePrefix.lastIndexOf('/');
                                pathPrefix = filePrefix.substring(0, lastSlashIdx + 1);
                                filePrefix = filePrefix.substring(lastSlashIdx + 1);
                            }

                            targetDir = new File(System.getProperty("user.dir"));
                            if (!pathPrefix.isEmpty()) {
                                targetDir = new File(targetDir, pathPrefix);
                            }

                            File[] files = targetDir.listFiles();
                            if (files != null) {
                                for (File file : files) {
                                    if (file.getName().startsWith(filePrefix)) {
                                        fileCandidates.add(file.getName());
                                    }
                                }
                            }
                        }

                        if (!fileCandidates.isEmpty()) {
                            if (fileCandidates.size() == 1) {
                                String match = fileCandidates.first();
                                String remainder = match.substring(filePrefix.length());
                                
                                if (!isCustomCompleter && targetDir != null) {
                                    File matchedFile = new File(targetDir, match);
                                    remainder += matchedFile.isDirectory() ? "/" : " ";
                                } else {
                                    remainder += " ";
                                }
                                
                                currentLine.append(remainder);
                                System.out.print(remainder);
                                System.out.flush();
                                tabCount = 0;
                            } else {
                                String longestPrefix = findLongestCommonPrefix(new ArrayList<>(fileCandidates));
                                if (longestPrefix.length() > filePrefix.length()) {
                                    String remainder = longestPrefix.substring(filePrefix.length());
                                    
                                    currentLine.append(remainder);
                                    System.out.print(remainder);
                                    System.out.flush();
                                    tabCount = 0; 
                                } else {
                                    if (tabCount == 1) {
                                        System.out.print("\u0007");
                                        System.out.flush();
                                    } else if (tabCount >= 2) {
                                        System.out.print("\r\n");
                                        StringBuilder optionsBuilder = new StringBuilder();
                                        for (String candidate : fileCandidates) {
                                            if (!isCustomCompleter && targetDir != null) {
                                                File checkDir = new File(targetDir, candidate);
                                                optionsBuilder.append(candidate).append(checkDir.isDirectory() ? "/ " : "  ");
                                            } else {
                                                optionsBuilder.append(candidate).append("  ");
                                            }
                                        }
                                        System.out.println(optionsBuilder.toString().stripTrailing());
                                        System.out.print("$ " + currentLine.toString());
                                        System.out.flush();
                                        tabCount = 0;
                                    }
                                }
                            }
                        } else {
                            System.out.print("\u0007");
                            System.out.flush();
                            tabCount = 0;
                        }
                    }
                }
                // Handle Backspace
                else if (c == 127 || c == '\b') {
                    tabCount = 0; 
                    if (currentLine.length() > 0) {
                        currentLine.setLength(currentLine.length() - 1);
                        System.out.print("\b \b");
                        System.out.flush();
                    }
                }
                // Handle standard text input
                else {
                    tabCount = 0; 
                    currentLine.append(c);
                    System.out.print(c);
                    System.out.flush();
                }
            }

            String input = currentLine.toString();
            currentLine.setLength(0); // Reset buffer for the next loop execution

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

            // Maintain references to active redirection wrappers so we can close them explicitly
            PrintStream customOut = null;
            PrintStream customErr = null;

            // Apply stdout redirection if present
            if (stdoutRedirectFile != null) {
                File file = new File(stdoutRedirectFile);
                if (file.getParentFile() != null) {
                    file.getParentFile().mkdirs();
                }
                customOut = new PrintStream(new FileOutputStream(file, appendStdout));
                System.setOut(customOut);
            }

            // Apply stderr redirection if present
            if (stderrRedirectFile != null) {
                File file = new File(stderrRedirectFile);
                if (file.getParentFile() != null) {
                    file.getParentFile().mkdirs();
                }
                customErr = new PrintStream(new FileOutputStream(file, appendStderr));
                System.setErr(customErr);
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
                // Handle the "complete" builtin command
                else if (command.equals("complete")) {
                    List<String> cleanParams = new ArrayList<>();
                    boolean registrationFlagFound = false;
                    boolean displayFlagFound = false;
                    boolean removeFlagFound = false;

                    for (int i = 1; i < commandArgs.size(); i++) {
                        String param = commandArgs.get(i);
                        if (param.equals("-c") || param.equals("-C")) {
                            registrationFlagFound = true;
                        } else if (param.equals("-p")) {
                            displayFlagFound = true;
                        } else if (param.equals("-r")) {
                            removeFlagFound = true;
                        } else {
                            cleanParams.add(param);
                        }
                    }

                    // Handle Removal Option: complete -r git
                    if (removeFlagFound && cleanParams.size() >= 1) {
                        String targetCmd = cleanParams.get(0);
                        customCompleters.remove(targetCmd);
                    }
                    // Handle Registration Option
                    else if (registrationFlagFound && cleanParams.size() >= 2) {
                        String scriptPath = cleanParams.get(0);
                        String targetCmd = cleanParams.get(1);
                        customCompleters.put(targetCmd, scriptPath);
                    } 
                    // Handle Display Option
                    else if (displayFlagFound && cleanParams.size() >= 1) {
                        String targetCmd = cleanParams.get(0);
                        if (customCompleters.containsKey(targetCmd)) {
                            String rawPath = customCompleters.get(targetCmd);
                            if (rawPath.startsWith("'") && rawPath.endsWith("'") && rawPath.length() > 1) {
                                rawPath = rawPath.substring(1, rawPath.length() - 1);
                            }
                            System.out.println("complete -C '" + rawPath + "' " + targetCmd);
                        } else {
                            System.out.println("complete: " + targetCmd + ": no completion specification");
                        }
                    }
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
                            commandToCheck.equals("cd") || commandToCheck.equals("complete")) {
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
                        
                        if (stdoutRedirectFile != null) {
                            if (appendStdout) {
                                pb.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(stdoutRedirectFile)));
                            } else {
                                pb.redirectOutput(new File(stdoutRedirectFile));
                            }
                        } else {
                            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        }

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
                // Restore streams and safely release underlying custom file buffers
                if (stdoutRedirectFile != null) {
                    System.setOut(originalOut);
                    if (customOut != null) {
                        customOut.close();
                    }
                }
                if (stderrRedirectFile != null) {
                    System.setErr(originalErr);
                    if (customErr != null) {
                        customErr.close();
                    }
                }
            }
        }
    }

    // Finds the longest shared initial substring among all candidates
    private static String findLongestCommonPrefix(List<String> strs) {
        if (strs == null || strs.isEmpty()) return "";
        String prefix = strs.get(0);
        for (int i = 1; i < strs.size(); i++) {
            while (strs.get(i).indexOf(prefix) != 0) {
                prefix = prefix.substring(0, prefix.length() - 1);
                if (prefix.isEmpty()) return "";
            }
        }
        return prefix;
    }

    // Configures POSIX terminal raw mode using the stty shell invocation
    private static void setTerminalRawMode() {
        try {
            String[] cmd = {"/bin/sh", "-c", "stty -icanon -echo min 1 < /dev/tty"};
            Runtime.getRuntime().exec(cmd).waitFor();
        } catch (Exception e) {
            // Silently absorb exceptions if environment constraints are hit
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