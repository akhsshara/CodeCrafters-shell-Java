import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

public class Main {
    private static final Map<String, String> customCompleters = new HashMap<>();

    private static class Job {
        int id;
        long pid;
        String command;
        Process process;
        long startOrder;

        Job(int id, long pid, String command, Process process, long startOrder) {
            this.id = id;
            this.pid = pid;
            this.command = command;
            this.process = process;
            this.startOrder = startOrder;
        }
    }

    private static final Map<Integer, Job> activeJobs = new ConcurrentHashMap<>();
    private static int nextJobId = 1;
    private static long nextJobOrder = 1;

    public static void main(String[] args) throws Exception {
        List<String> builtins = Arrays.asList("echo", "exit", "pwd", "cd", "type", "complete", "jobs");
        setTerminalRawMode();

        InputStream in = System.in;
        StringBuilder currentLine = new StringBuilder();
        int tabCount = 0;

        while (true) {
            System.out.print("$ " + currentLine);
            System.out.flush();

            while (true) {
                int readByte = in.read();
                if (readByte == -1) {
                    return;
                }

                char c = (char) readByte;

                if (c == '\n' || c == '\r') {
                    System.out.print("\r\n");
                    tabCount = 0;
                    break;
                } else if (c == '\t') {
                    tabCount++;
                    String currentInput = currentLine.toString();

                    if (currentInput.isEmpty()) {
                        System.out.print("\u0007");
                        System.out.flush();
                        tabCount = 0;
                        continue;
                    }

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
                                    } else {
                                        System.out.print("\r\n");
                                        StringBuilder optionsBuilder = new StringBuilder();
                                        for (String candidate : candidates) {
                                            optionsBuilder.append(candidate).append("  ");
                                        }
                                        System.out.println(optionsBuilder.toString().trim());
                                        System.out.print("$ " + currentLine);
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
                    } else {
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
                                    precedingWord = parsedTokens.get(parsedTokens.size() 