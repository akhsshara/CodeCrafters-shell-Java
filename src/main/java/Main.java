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
import java.util.concurrent.ConcurrentHashMap;

public class Main {
    // Map to store registered custom autocomplete scripts (Command -> Script Path)
    private static final Map<String, String> customCompleters = new HashMap<>();

    // Container to hold background job details
    private static class Job {
        int id;
        long pid;
        String command;
        Process process;

        Job(int id, long pid, String command, Process process) {
            this.id = id;
            this.pid = pid;
            this.command = command;
            this.process = process;
        }
    }

    // Thread-safe map to track active background jobs (Job ID -> Job)
    private static final Map<Integer, Job> activeJobs = new ConcurrentHashMap<>();
    private static int nextJobId = 1;

    public static void main(String[] args) throws Exception {
        // List of builtins available for autocompletion
        List<String> builtins = Arrays.asList("echo", "exit", "pwd", "cd", "type", "complete", "jobs");

        // Set the terminal to raw mode to read characters instantly without waiting for Enter
        setTerminalRawMode();

        InputStream in = System.in;
        StringBuilder currentLine = new StringBuilder();
        
        // Track consecutive tab presses
        int tabCount = 0;

        while (true) {
            // --- Helper lists to calculate current (+) and previous (-) active jobs dynamically ---
            List<Integer> aliveJobIds = new ArrayList<>();
            TreeSet<Integer> sortedJobIdsForSymbol = new TreeSet<>(activeJobs.keySet());
            for (int jobId : sortedJobIdsForSymbol) {
                Job job = activeJobs.get(jobId);
                if (job != null && job.process.isAlive()) {
                    aliveJobIds.add(jobId);
                }
            }
            int currentJobId = aliveJobIds.isEmpty() ? -1 : aliveJobIds.get(aliveJobIds.size() - 1);
            int previousJobId = aliveJobIds.size() < 2 ? -1 : aliveJobIds.get(aliveJobIds.size() - 2);

            // --- Reap completed background processes BEFORE the prompt ---
            TreeSet<Integer> backgroundCheckIds = new TreeSet<>(activeJobs.keySet());
            for (int jobId : backgroundCheckIds) {
                Job job = activeJobs.get(jobId);
                if (job != null && !job.process.isAlive()) {
                    String finishedCmd = job.command;
                    if (finishedCmd.endsWith("&")) {
                        finishedCmd = finishedCmd.substring(0, finishedCmd.length() - 1).trim();
                    }
                    
                    // Determine symbol based on its status right before it finished
                    String symbol = " ";
                    if (jobId == currentJobId) symbol = "+";
                    else if (jobId == previousJobId) symbol = "-";

                    System.out.printf("[%d]%s  %-21s%s\n", job.id, symbol, "Done", finishedCmd);
                    System.out.flush();
                    activeJobs.remove(jobId);
                }
            }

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
                // Handle Tab key (Autocompletion)
                else if (c == '\t') {
                    tabCount++;
                    String currentInput = currentLine.toString();
                    
                    if (currentInput.isEmpty()) {
                        System.out.print("\u0007");
                        System.out.flush(); 
                        tabCount = 0;
                        continue;
                    }

                    // --- SCENARIO A: Command Name Autocompletion ---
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
                    // --- SCENARIO B: Argument Autocompletion ---
                    else {
                        List<String> parsedTokens = parseArguments(currentInput);
                        String baseCommand = parsedTokens.isEmpty() ? "" : parsedTokens.get(0);
                        
                        int lastSpaceIdx = currentInput.lastIndexOf(' ');
                        String filePrefix = currentInput.substring(lastSpaceIdx + 1);

                        TreeSet<String> fileCandidates = new TreeSet<>();
                        boolean isCustomCompleter = false;

                        if (baseCommand.equals("complete") && filePrefix.startsWith("-") && parsedTokens.size() <= 2) {
                            if ("-c".startsWith(filePrefix)) fileCandidates.add("-c");
                            if ("-C".startsWith(filePrefix)) fileCandidates.add("-C");
                            if ("-p".startsWith(filePrefix)) fileCandidates.add("-p");
                            if ("-r".startsWith(filePrefix)) fileCandidates.add("-r");
                        }

                        String targetContextCommand = baseCommand;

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
                            } catch (Exception e) {}
                        }

                        File targetDir = null;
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

            String input = currentLine.toString().trim();
            currentLine.setLength(0); // Reset buffer

            if (input.isEmpty()) {
                continue;
            }

            // Check if the command should run in the background
            boolean isBackground = false;
            String originalCommandString = input;
            if (input.endsWith("&")) {
                isBackground = true;
                input = input.substring(0, input.length() - 1).trim();
            }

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

            List<String> commandArgs = argsList;
            if (redirectIndex != -1) {
                commandArgs = new ArrayList<>(argsList.subList(0, redirectIndex));
            }

            if (commandArgs.isEmpty()) {
                continue;
            }

            String command = commandArgs.get(0);

            // Execute shell builtins inside a redirection-aware scope
            if (builtins.contains(command) || command.equals("complete")) {
                PrintStream outStream = System.out;
                PrintStream errStream = System.err;
                FileOutputStream outFos = null;
                FileOutputStream errFos = null;

                try {
                    if (stdoutRedirectFile != null) {
                        outFos = new FileOutputStream(stdoutRedirectFile, appendStdout);
                        outStream = new PrintStream(outFos);
                    }
                    if (stderrRedirectFile != null) {
                        errFos = new FileOutputStream(stderrRedirectFile, appendStderr);
                        errStream = new PrintStream(errFos);
                    }

                    if (command.equals("jobs")) {
                        // Recalculate dynamic symbols again directly inside 'jobs' call
                        List<Integer> currentAliveIds = new ArrayList<>();
                        TreeSet<Integer> sortedJobIds = new TreeSet<>(activeJobs.keySet());
                        for (int jobId : sortedJobIds) {
                            Job job = activeJobs.get(jobId);
                            if (job != null && job.process.isAlive()) {
                                currentAliveIds.add(jobId);
                            }
                        }
                        int jobsCurrentId = currentAliveIds.isEmpty() ? -1 : currentAliveIds.get(currentAliveIds.size() - 1);
                        int jobsPreviousId = currentAliveIds.size() < 2 ? -1 : currentAliveIds.get(currentAliveIds.size() - 2);

                        for (int jobId : sortedJobIds) {
                            Job job = activeJobs.get(jobId);
                            if (job != null) {
                                String symbol = " ";
                                if (jobId == jobsCurrentId) symbol = "+";
                                else if (jobId == jobsPreviousId) symbol = "-";

                                if (job.process.isAlive()) {
                                    outStream.printf("[%d]%s  %-24s%s\n", job.id, symbol, "Running", job.command);
                                } else {
                                    String finishedCmd = job.command;
                                    if (finishedCmd.endsWith("&")) {
                                        finishedCmd = finishedCmd.substring(0, finishedCmd.length() - 1).trim();
                                    }
                                    outStream.printf("[%d]%s  %-21s%s\n", job.id, symbol, "Done", finishedCmd);
                                    activeJobs.remove(jobId);
                                }
                            }
                        }
                    } else if (command.equals("exit")) {
                        break;
                    } else if (command.equals("echo")) {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 1; i < commandArgs.size(); i++) {
                            sb.append(commandArgs.get(i));
                            if (i < commandArgs.size() - 1) sb.append(" ");
                        }
                        outStream.println(sb.toString());
                    } else if (command.equals("pwd")) {
                        outStream.println(System.getProperty("user.dir"));
                    } else if (command.equals("cd")) {
                        if (commandArgs.size() > 1) {
                            String path = commandArgs.get(1);
                            File targetDir = path.equals("~") ? new File(System.getenv("HOME")) : new File(path);
                            if (!targetDir.isAbsolute()) {
                                targetDir = new File(System.getProperty("user.dir"), path);
                            }
                            if (targetDir.exists() && targetDir.isDirectory()) {
                                System.setProperty("user.dir", targetDir.getCanonicalPath());
                            } else {
                                errStream.println("cd: " + path + ": No such file or directory");
                            }
                        }
                    } else if (command.equals("type")) {
                        if (commandArgs.size() > 1) {
                            String commandToCheck = commandArgs.get(1);
                            if (builtins.contains(commandToCheck)) {
                                outStream.println(commandToCheck + " is a shell builtin");
                            } else {
                                String executablePath = findInPath(commandToCheck);
                                if (executablePath != null) {
                                    outStream.println(commandToCheck + " is " + executablePath);
                                } else {
                                    errStream.println(commandToCheck + ": not found");
                                }
                            }
                        }
                    } else if (command.equals("complete")) {
                        List<String> cleanParams = new ArrayList<>();
                        boolean registrationFlagFound = false;
                        boolean displayFlagFound = false;
                        boolean removeFlagFound = false;

                        for (int i = 1; i < commandArgs.size(); i++) {
                            String param = commandArgs.get(i);
                            if (param.equals("-c") || param.equals("-C")) registrationFlagFound = true;
                            else if (param.equals("-p")) displayFlagFound = true;
                            else if (param.equals("-r")) removeFlagFound = true;
                            else cleanParams.add(param);
                        }

                        if (removeFlagFound && cleanParams.size() >= 1) {
                            customCompleters.remove(cleanParams.get(0));
                        } else if (registrationFlagFound && cleanParams.size() >= 2) {
                            customCompleters.put(cleanParams.get(1), cleanParams.get(0));
                        } else if (displayFlagFound && cleanParams.size() >= 1) {
                            String targetCmd = cleanParams.get(0);
                            if (customCompleters.containsKey(targetCmd)) {
                                outStream.println("complete -C '" + customCompleters.get(targetCmd) + "' " + targetCmd);
                            } else {
                                outStream.println("complete: " + targetCmd + ": no completion specification");
                            }
                        }
                    }
                } finally {
                    if (outFos != null) {
                        outStream.flush();
                        outFos.close();
                    }
                    if (errFos != null) {
                        errStream.flush();
                        errFos.close();
                    }
                }
                continue; 
            }

            // Handle running external programs (Foreground or Background)
            String executablePath = findInPath(command);
            if (executablePath != null) {
                if (isBackground) {
                    int jobId = nextJobId++;

                    ProcessBuilder pb = new ProcessBuilder(commandArgs);
                    if (stdoutRedirectFile != null) {
                        pb.redirectOutput(appendStdout ? ProcessBuilder.Redirect.appendTo(new File(stdoutRedirectFile)) : ProcessBuilder.Redirect.to(new File(stdoutRedirectFile)));
                    }
                    if (stderrRedirectFile != null) {
                        pb.redirectError(appendStderr ? ProcessBuilder.Redirect.appendTo(new File(stderrRedirectFile)) : ProcessBuilder.Redirect.to(new File(stderrRedirectFile)));
                    }
                    
                    Process process = pb.start();
                    long pid = process.pid();
                    
                    Job job = new Job(jobId, pid, originalCommandString, process);
                    activeJobs.put(jobId, job);
                    
                    System.out.println("[" + jobId + "] " + pid);
                    System.out.flush();

                    Thread bgThread = new Thread(() -> {
                        try {
                            process.waitFor();
                        } catch (Exception e) {}
                    });
                    bgThread.start();
                } else {
                    // Standard Foreground Execution
                    ProcessBuilder pb = new ProcessBuilder(commandArgs);
                    if (stdoutRedirectFile != null) {
                        pb.redirectOutput(appendStdout ? ProcessBuilder.Redirect.appendTo(new File(stdoutRedirectFile)) : ProcessBuilder.Redirect.to(new File(stdoutRedirectFile)));
                    } else {
                        pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                    }
                    if (stderrRedirectFile != null) {
                        pb.redirectError(appendStderr ? ProcessBuilder.Redirect.appendTo(new File(stderrRedirectFile)) : ProcessBuilder.Redirect.to(new File(stderrRedirectFile)));
                    } else {
                        pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                    }
                    Process process = pb.start();
                    process.waitFor();
                }
            } else {
                System.err.println(command + ": command not found");
            }
        }
    }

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

    private static void setTerminalRawMode() {
        try {
            String[] cmd = {"/bin/sh", "-c", "stty -icanon -echo min 1 < /dev/tty"};
            Runtime.getRuntime().exec(cmd).waitFor();
        } catch (Exception e) {}
    }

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
            } else if (c == '\\' && inDoubleQuotes) {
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
            } else if (c == '\'' && !inDoubleQuotes) {
                inSingleQuotes = !inSingleQuotes;
                hasContent = true; 
            } else if (c == '"' && !inSingleQuotes) {
                inDoubleQuotes = !inDoubleQuotes;
                hasContent = true;
            } else if (c == ' ' && !inSingleQuotes && !inDoubleQuotes) {
                if (currentArg.length() > 0 || hasContent) {
                    list.add(currentArg.toString());
                    currentArg.setLength(0);
                    hasContent = false;
                }
            } else {
                currentArg.append(c);
                hasContent = true;
            }
        }
        if (currentArg.length() > 0 || hasContent) {
            list.add(currentArg.toString());
        }
        return list;
    }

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