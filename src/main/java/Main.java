import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

public class Main {
    private static final String PROMPT = "$ ";
    private static final List<String> BUILTINS =
            List.of("cd", "echo", "exit", "jobs", "pwd", "type");
    private static final List<String> COMPLETION_BUILTINS = List.of("echo", "exit");
    private static Path currentDir = Paths.get("").toAbsolutePath().normalize();
    private static long nextBackgroundJobNumber = 1;
    private static final List<BackgroundJob> backgroundJobs = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        if (System.console() != null && runInteractiveShell()) {
            return;
        }

        runBatchShell();
    }

    private static boolean runInteractiveShell() {
        String ttyState = null;
        try {
            ttyState = captureTtyState();
            if (ttyState == null || !enableRawMode()) {
                return false;
            }

            StringBuilder buffer = new StringBuilder();
            CompletionState completionState = new CompletionState();
            printPrompt();

            while (true) {
                int value = System.in.read();
                if (value == -1) {
                    return true;
                }

                char c = (char) value;
                if (c == '\r' || c == '\n') {
                    System.out.println();
                    if (!processLine(buffer.toString())) {
                        return true;
                    }
                    buffer.setLength(0);
                    completionState.reset();
                    printPrompt();
                    continue;
                }

                if (c == '\t') {
                    handleTabCompletion(buffer, completionState);
                    continue;
                }

                if (c == 127 || c == 8) {
                    if (!buffer.isEmpty()) {
                        buffer.deleteCharAt(buffer.length() - 1);
                        System.out.print("\b \b");
                        System.out.flush();
                    }
                    completionState.reset();
                    continue;
                }

                buffer.append(c);
                System.out.print(c);
                System.out.flush();
                completionState.reset();
            }
        } catch (Exception e) {
            return false;
        } finally {
            restoreTtyState(ttyState);
        }
    }

    private static void runBatchShell() throws IOException, InterruptedException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));

        while (true) {
            printPrompt();

            String line = reader.readLine();
            if (line == null) {
                return;
            }

            if (!processLine(line)) {
                return;
            }
        }
    }

    private static void printPrompt() {
        System.out.print(PROMPT);
        System.out.flush();
    }

    private static String captureTtyState() throws IOException, InterruptedException {
        Process process =
                new ProcessBuilder("sh", "-c", "stty -g < /dev/tty")
                        .redirectErrorStream(true)
                        .start();

        String state =
                new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        if (process.waitFor() != 0 || state.isEmpty()) {
            return null;
        }

        return state;
    }

    private static boolean enableRawMode() throws IOException, InterruptedException {
        return runTtyCommand("stty -icanon -echo min 1 time 0 < /dev/tty");
    }

    private static void restoreTtyState(String state) {
        if (state == null || state.isEmpty()) {
            return;
        }

        try {
            runTtyCommand("stty " + state + " < /dev/tty");
        } catch (IOException | InterruptedException ignored) {
        }
    }

    private static boolean runTtyCommand(String command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start();
        process.getInputStream().readAllBytes();
        return process.waitFor() == 0;
    }

    private static void handleTabCompletion(StringBuilder buffer, CompletionState state) {
        CompletionTarget target = resolveCompletionTarget(buffer);
        if (target == null) {
            bell();
            state.reset();
            return;
        }

        List<CompletionMatch> matches =
                target.mode == CompletionMode.COMMAND
                        ? collectCommandMatches(target.prefix)
                        : collectPathMatches(target.searchDirectory, target.prefix);

        if (matches.isEmpty()) {
            bell();
            state.reset();
            return;
        }

        if (matches.size() == 1) {
            applyCompletion(
                    buffer,
                    target,
                    matches.getFirst(),
                    target.mode == CompletionMode.COMMAND
                            ? " "
                            : (matches.getFirst().directory ? "/" : " "));
            state.reset();
            return;
        }

        List<String> names = matches.stream().map(CompletionMatch::displayName).toList();
        String lcp = longestCommonPrefix(names);
        if (lcp.length() > target.prefix.length()) {
            applyCompletion(buffer, target, new CompletionMatch(lcp, false), "");
            state.reset();
            return;
        }

        String key = target.mode + "|" + target.searchDirectory + "|" + target.token;
        if (key.equals(state.key) && names.equals(state.matches)) {
            System.out.println();
            System.out.println(String.join("  ", formatMatches(matches)));
            printPrompt();
            System.out.print(buffer);
            System.out.flush();
            state.reset();
            return;
        }

        bell();
        state.key = key;
        state.matches = List.copyOf(names);
    }

    private static CompletionTarget resolveCompletionTarget(StringBuilder buffer) {
        String current = buffer.toString();
        int tokenStart = lastWhitespaceIndex(current) + 1;
        String token = current.substring(tokenStart);

        if (tokenStart == 0) {
            if (token.isEmpty()) {
                return null;
            }
            return new CompletionTarget(CompletionMode.COMMAND, tokenStart, token, "", currentDir);
        }

        if (token.isEmpty()) {
            return new CompletionTarget(CompletionMode.PATH, tokenStart, token, "", "", currentDir);
        }

        int slashIndex = token.lastIndexOf('/');
        String directoryPart = slashIndex >= 0 ? token.substring(0, slashIndex + 1) : "";
        String prefix = slashIndex >= 0 ? token.substring(slashIndex + 1) : token;
        Path searchDirectory =
                directoryPart.isEmpty() ? currentDir : resolveRelativeDirectory(directoryPart);

        if (searchDirectory == null) {
            return null;
        }

        return new CompletionTarget(
                CompletionMode.PATH, tokenStart, token, directoryPart, prefix, searchDirectory);
    }

    private static Path resolveRelativeDirectory(String directoryPart) {
        Path path = Paths.get(directoryPart);
        Path resolved = path.isAbsolute() ? path.normalize() : currentDir.resolve(path).normalize();
        return Files.isDirectory(resolved) ? resolved : null;
    }

    private static void applyCompletion(
            StringBuilder buffer, CompletionTarget target, CompletionMatch match, String trailing) {
        String completion =
                (target.mode == CompletionMode.COMMAND
                                ? match.displayName
                                : target.directoryPart + match.displayName)
                        + trailing;

        String suffix = completion.substring(target.token.length());
        buffer.append(suffix);
        System.out.print(suffix);
        System.out.flush();
    }

    private static void bell() {
        System.out.print('\u0007');
        System.out.flush();
    }

    private static int lastWhitespaceIndex(String value) {
        for (int i = value.length() - 1; i >= 0; i--) {
            if (Character.isWhitespace(value.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    private static List<CompletionMatch> collectCommandMatches(String prefix) {
        Set<String> matches = new TreeSet<>();

        for (String builtin : COMPLETION_BUILTINS) {
            if (builtin.startsWith(prefix)) {
                matches.add(builtin);
            }
        }

        String pathEnv = System.getenv("PATH");
        if (pathEnv != null && !pathEnv.isEmpty()) {
            for (String directory : pathEnv.split(java.io.File.pathSeparator)) {
                Path base = directory.isEmpty() ? currentDir : Paths.get(directory);
                if (!Files.isDirectory(base)) {
                    continue;
                }

                try (DirectoryStream<Path> stream = Files.newDirectoryStream(base)) {
                    for (Path entry : stream) {
                        if (!Files.isRegularFile(entry) || !isExecutable(entry)) {
                            continue;
                        }

                        String name = completionDisplayName(entry.getFileName().toString());
                        if (name.startsWith(prefix)) {
                            matches.add(name);
                        }
                    }
                } catch (IOException ignored) {
                }
            }
        }

        List<CompletionMatch> result = new ArrayList<>();
        for (String match : matches) {
            result.add(new CompletionMatch(match, false));
        }
        return result;
    }

    private static List<CompletionMatch> collectPathMatches(Path searchDirectory, String prefix) {
        List<CompletionMatch> matches = new ArrayList<>();

        try (DirectoryStream<Path> stream = Files.newDirectoryStream(searchDirectory)) {
            for (Path entry : stream) {
                String name = entry.getFileName().toString();
                if (!name.startsWith(prefix)) {
                    continue;
                }
                matches.add(new CompletionMatch(name, Files.isDirectory(entry)));
            }
        } catch (IOException ignored) {
        }

        matches.sort(
                (left, right) -> {
                    String leftName = left.displayName() + (left.directory ? "/" : "");
                    String rightName = right.displayName() + (right.directory ? "/" : "");
                    return leftName.compareTo(rightName);
                });

        return matches;
    }

    private static List<String> formatMatches(List<CompletionMatch> matches) {
        List<String> formatted = new ArrayList<>();
        for (CompletionMatch match : matches) {
            formatted.add(match.displayName() + (match.directory ? "/" : ""));
        }
        return formatted;
    }

    private static String completionDisplayName(String fileName) {
        if (!isWindows()) {
            return fileName;
        }

        String lower = fileName.toLowerCase(Locale.ROOT);
        for (String extension : windowsExecutableExtensions()) {
            String lowerExtension = extension.toLowerCase(Locale.ROOT);
            if (lower.endsWith(lowerExtension)) {
                return fileName.substring(0, fileName.length() - extension.length());
            }
        }

        return fileName;
    }

    private static String longestCommonPrefix(List<String> values) {
        String prefix = values.getFirst();
        for (int i = 1; i < values.size(); i++) {
            String value = values.get(i);
            int limit = Math.min(prefix.length(), value.length());
            int index = 0;
            while (index < limit && prefix.charAt(index) == value.charAt(index)) {
                index++;
            }
            prefix = prefix.substring(0, index);
            if (prefix.isEmpty()) {
                break;
            }
        }

        return prefix;
    }

    private static final class CompletionState {
        private String key;
        private List<String> matches;

        private void reset() {
            key = null;
            matches = null;
        }
    }

    private static final class CompletionMatch {
        private final String displayName;
        private final boolean directory;

        private CompletionMatch(String displayName, boolean directory) {
            this.displayName = displayName;
            this.directory = directory;
        }

        private String displayName() {
            return displayName;
        }
    }

    private enum CompletionMode {
        COMMAND,
        PATH
    }

    private static final class CompletionTarget {
        private final CompletionMode mode;
        private final int tokenStart;
        private final String token;
        private final String directoryPart;
        private final String prefix;
        private final Path searchDirectory;

        private CompletionTarget(
                CompletionMode mode,
                int tokenStart,
                String token,
                String directoryPart,
                Path searchDirectory) {
            this.mode = mode;
            this.tokenStart = tokenStart;
            this.token = token;
            this.directoryPart = directoryPart;
            this.prefix = token;
            this.searchDirectory = searchDirectory;
        }

        private CompletionTarget(
                CompletionMode mode,
                int tokenStart,
                String token,
                String directoryPart,
                String prefix,
                Path searchDirectory) {
            this.mode = mode;
            this.tokenStart = tokenStart;
            this.token = token;
            this.directoryPart = directoryPart;
            this.prefix = prefix;
            this.searchDirectory = searchDirectory;
        }
    }

    private static boolean processLine(String line) throws IOException, InterruptedException {
        line = line.trim();
        if (line.isEmpty()) {
            return true;
        }

        ParsedCommand parsed = parseCommand(line);
        if (parsed.words.isEmpty()) {
            return true;
        }

        prepareRedirections(parsed);

        String command = parsed.words.get(0);
        List<String> commandArgs = parsed.words.subList(1, parsed.words.size());

        if ("exit".equals(command)) {
            return false;
        }

        if ("jobs".equals(command)) {
            printJobs();
            return true;
        }

        if ("echo".equals(command)) {
            writeStdout(String.join(" ", commandArgs), parsed.stdoutRedirect);
            return true;
        }

        if ("type".equals(command)) {
            handleType(commandArgs, parsed.stdoutRedirect);
            return true;
        }

        if ("pwd".equals(command)) {
            writeStdout(currentDir.toString(), parsed.stdoutRedirect);
            return true;
        }

        if ("cd".equals(command)) {
            handleCd(commandArgs, parsed.stderrRedirect);
            return true;
        }

        String executable = findExecutable(command);
        if (executable == null) {
            writeStdout(command + ": command not found", parsed.stdoutRedirect);
            return true;
        }

        if (parsed.background) {
            startBackgroundProcess(
                    command, executable, commandArgs, parsed.stdoutRedirect, parsed.stderrRedirect);
            return true;
        }

        runExecutable(
                command, executable, commandArgs, parsed.stdoutRedirect, parsed.stderrRedirect);
        return true;
    }

    private static void startBackgroundProcess(
            String command,
            String executable,
            List<String> args,
            Redirection stdoutRedirect,
            Redirection stderrRedirect)
            throws IOException {
        List<String> commandLine = new ArrayList<>();
        if (isWindows()) {
            commandLine.add(executable);
            commandLine.addAll(args);
        } else {
            commandLine.add("bash");
            commandLine.add("-c");
            commandLine.add("exec -a \"$1\" \"$2\" \"${@:3}\"");
            commandLine.add("shell");
            commandLine.add(command);
            commandLine.add(executable);
            commandLine.addAll(args);
        }

        ProcessBuilder builder = new ProcessBuilder(commandLine);
        builder.directory(currentDir.toFile());
        configureRedirects(builder, stdoutRedirect, stderrRedirect);
        Process process = builder.start();
        backgroundJobs.add(
                new BackgroundJob(
                        nextBackgroundJobNumber++,
                        process,
                        buildBackgroundCommandLine(command, args)));
        System.out.println(
                "["
                        + backgroundJobs.get(backgroundJobs.size() - 1).jobNumber
                        + "] "
                        + process.pid());
    }

    private static String buildBackgroundCommandLine(String command, List<String> args) {
        StringBuilder builder = new StringBuilder(command);
        for (String arg : args) {
            builder.append(' ').append(arg);
        }
        builder.append(" &");
        return builder.toString();
    }

    private static void printJobs() {
        backgroundJobs.removeIf(job -> !job.process.isAlive());

        for (int i = 0; i < backgroundJobs.size(); i++) {
            BackgroundJob job = backgroundJobs.get(i);
            String marker = i == backgroundJobs.size() - 1 ? "+" : "-";
            System.out.println(
                    String.format(
                            "[%d]%s  %-24s %s", job.jobNumber, marker, "Running", job.commandLine));
        }
    }

    private static void prepareRedirections(ParsedCommand parsed) throws IOException {
        if (parsed.stdoutRedirect != null) {
            touchRedirection(parsed.stdoutRedirect);
        }

        if (parsed.stderrRedirect != null) {
            touchRedirection(parsed.stderrRedirect);
        }
    }

    private static void handleType(List<String> args, Redirection stdoutRedirect)
            throws IOException {
        if (args.isEmpty()) {
            return;
        }

        String command = args.get(0);
        if (BUILTINS.contains(command)) {
            writeStdout(command + " is a shell builtin", stdoutRedirect);
            return;
        }

        String executable = findExecutable(command);
        if (executable != null) {
            writeStdout(command + " is " + executable, stdoutRedirect);
        } else {
            writeStdout(command + ": not found", stdoutRedirect);
        }
    }

    private static void handleCd(List<String> args, Redirection stderrRedirect) throws IOException {
        if (args.isEmpty()) {
            return;
        }

        String target = args.get(0);
        Path destination;

        if ("~".equals(target)) {
            destination = resolveHomeDirectory();
            if (destination == null) {
                writeStderr("cd: ~: No such file or directory", stderrRedirect);
                return;
            }
        } else {
            Path requested = Paths.get(target);
            destination =
                    requested.isAbsolute()
                            ? requested.normalize()
                            : currentDir.resolve(requested).normalize();
        }

        if (!Files.isDirectory(destination)) {
            writeStderr("cd: " + target + ": No such file or directory", stderrRedirect);
            return;
        }

        currentDir = destination.toAbsolutePath().normalize();
    }

    private static Path resolveHomeDirectory() {
        String home = System.getenv("HOME");
        if (home != null && !home.isEmpty()) {
            return Paths.get(home).toAbsolutePath().normalize();
        }

        String userHome = System.getProperty("user.home");
        if (userHome != null && !userHome.isEmpty()) {
            return Paths.get(userHome).toAbsolutePath().normalize();
        }

        String userProfile = System.getenv("USERPROFILE");
        if (userProfile != null && !userProfile.isEmpty()) {
            return Paths.get(userProfile).toAbsolutePath().normalize();
        }

        return null;
    }

    private static String findExecutable(String command) {
        Path commandPath = Paths.get(command);
        if (commandPath.getParent() != null || commandPath.isAbsolute()) {
            Path candidate =
                    commandPath.isAbsolute()
                            ? commandPath.normalize()
                            : currentDir.resolve(commandPath).normalize();
            String resolved = resolveExecutable(candidate);
            if (resolved != null) {
                return resolved;
            }
        }

        String pathEnv = System.getenv("PATH");
        if (pathEnv == null || pathEnv.isEmpty()) {
            return null;
        }

        for (String directory : pathEnv.split(java.io.File.pathSeparator)) {
            Path base = directory.isEmpty() ? currentDir : Paths.get(directory);
            Path candidate = base.resolve(command).normalize();
            String resolved = resolveExecutable(candidate);
            if (resolved != null) {
                return resolved;
            }

            if (isWindows() && !hasExtension(command)) {
                for (String extension : windowsExecutableExtensions()) {
                    Path withExtension = base.resolve(command + extension).normalize();
                    resolved = resolveExecutable(withExtension);
                    if (resolved != null) {
                        return resolved;
                    }
                }
            }
        }

        return null;
    }

    private static String resolveExecutable(Path candidate) {
        if (Files.isRegularFile(candidate) && isExecutable(candidate)) {
            return candidate.toAbsolutePath().normalize().toString();
        }

        return null;
    }

    private static boolean isExecutable(Path candidate) {
        if (!Files.isRegularFile(candidate)) {
            return false;
        }

        if (isWindows()) {
            String fileName = candidate.getFileName().toString().toLowerCase(Locale.ROOT);
            for (String extension : windowsExecutableExtensions()) {
                if (fileName.endsWith(extension.toLowerCase(Locale.ROOT))) {
                    return true;
                }
            }
        }

        return Files.isExecutable(candidate);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
    }

    private static boolean hasExtension(String command) {
        String fileName = Paths.get(command).getFileName().toString();
        return fileName.contains(".");
    }

    private static List<String> windowsExecutableExtensions() {
        String pathext = System.getenv("PATHEXT");
        if (pathext == null || pathext.isEmpty()) {
            return List.of(".exe", ".bat", ".cmd", ".com");
        }

        String[] parts = pathext.split(java.io.File.pathSeparator);
        List<String> extensions = new ArrayList<>();
        for (String part : parts) {
            if (!part.isEmpty()) {
                extensions.add(part.startsWith(".") ? part : "." + part);
            }
        }

        if (extensions.isEmpty()) {
            return List.of(".exe", ".bat", ".cmd", ".com");
        }

        return extensions;
    }

    private static void runExecutable(
            String command,
            String executable,
            List<String> args,
            Redirection stdoutRedirect,
            Redirection stderrRedirect)
            throws IOException, InterruptedException {
        List<String> commandLine = new ArrayList<>();
        if (isWindows()) {
            commandLine.add(executable);
            commandLine.addAll(args);
        } else {
            commandLine.add("bash");
            commandLine.add("-c");
            commandLine.add("exec -a \"$1\" \"$2\" \"${@:3}\"");
            commandLine.add("shell");
            commandLine.add(command);
            commandLine.add(executable);
            commandLine.addAll(args);
        }

        ProcessBuilder builder = new ProcessBuilder(commandLine);
        builder.directory(currentDir.toFile());
        configureRedirects(builder, stdoutRedirect, stderrRedirect);
        Process process = builder.start();
        process.waitFor();
    }

    private static void configureRedirects(
            ProcessBuilder builder, Redirection stdoutRedirect, Redirection stderrRedirect) {
        if (stdoutRedirect == null) {
            builder.redirectOutput(ProcessBuilder.Redirect.INHERIT);
        } else {
            builder.redirectOutput(
                    stdoutRedirect.append
                            ? ProcessBuilder.Redirect.appendTo(stdoutRedirect.path.toFile())
                            : ProcessBuilder.Redirect.to(stdoutRedirect.path.toFile()));
        }

        if (stderrRedirect == null) {
            builder.redirectError(ProcessBuilder.Redirect.INHERIT);
        } else {
            builder.redirectError(
                    stderrRedirect.append
                            ? ProcessBuilder.Redirect.appendTo(stderrRedirect.path.toFile())
                            : ProcessBuilder.Redirect.to(stderrRedirect.path.toFile()));
        }
    }

    private static void writeStdout(String text, Redirection redirect) throws IOException {
        if (redirect == null) {
            System.out.println(text);
            return;
        }

        writeText(redirect.path, text + System.lineSeparator(), redirect.append);
    }

    private static void writeStderr(String text, Redirection redirect) throws IOException {
        if (redirect == null) {
            System.err.println(text);
            return;
        }

        writeText(redirect.path, text + System.lineSeparator(), redirect.append);
    }

    private static void writeText(Path path, String text, boolean append) throws IOException {
        if (append) {
            Files.writeString(
                    path,
                    text,
                    StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
        } else {
            Files.writeString(
                    path,
                    text,
                    StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.TRUNCATE_EXISTING);
        }
    }

    private static void touchRedirection(Redirection redirect) throws IOException {
        if (redirect.append) {
            Files.writeString(
                    redirect.path,
                    "",
                    StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
        } else {
            Files.writeString(
                    redirect.path,
                    "",
                    StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.TRUNCATE_EXISTING);
        }
    }

    private static ParsedCommand parseCommand(String line) {
        List<String> tokens = tokenize(line);
        List<String> words = new ArrayList<>();
        Redirection stdoutRedirect = null;
        Redirection stderrRedirect = null;
        boolean background = false;

        if (!tokens.isEmpty() && "&".equals(tokens.get(tokens.size() - 1))) {
            background = true;
            tokens = new ArrayList<>(tokens.subList(0, tokens.size() - 1));
        }

        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if (isStdoutRedirection(token) || isStderrRedirection(token)) {
                if (i + 1 >= tokens.size()) {
                    continue;
                }

                Path target = resolvePath(tokens.get(++i));
                boolean append = token.endsWith(">>");
                if (isStdoutRedirection(token)) {
                    stdoutRedirect = new Redirection(target, append);
                } else {
                    stderrRedirect = new Redirection(target, append);
                }
                continue;
            }

            words.add(token);
        }

        return new ParsedCommand(words, stdoutRedirect, stderrRedirect, background);
    }

    private static boolean isStdoutRedirection(String token) {
        return ">".equals(token) || "1>".equals(token) || ">>".equals(token) || "1>>".equals(token);
    }

    private static boolean isStderrRedirection(String token) {
        return "2>".equals(token) || "2>>".equals(token);
    }

    private static Path resolvePath(String raw) {
        Path path = Paths.get(raw);
        return path.isAbsolute() ? path.normalize() : currentDir.resolve(path).normalize();
    }

    private static List<String> tokenize(String line) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingle = false;
        boolean inDouble = false;
        boolean escapingOutside = false;
        boolean tokenStarted = false;

        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);

            if (escapingOutside) {
                current.append(c);
                tokenStarted = true;
                escapingOutside = false;
                continue;
            }

            if (inSingle) {
                if (c == '\'') {
                    inSingle = false;
                } else {
                    current.append(c);
                    tokenStarted = true;
                }
                continue;
            }

            if (inDouble) {
                if (c == '"') {
                    inDouble = false;
                    continue;
                }

                if (c == '\\') {
                    if (i + 1 < line.length()) {
                        char next = line.charAt(i + 1);
                        if (next == '"'
                                || next == '\\'
                                || next == '$'
                                || next == '`'
                                || next == '\n') {
                            current.append(next);
                            tokenStarted = true;
                            i++;
                            continue;
                        }
                    }
                    current.append(c);
                    tokenStarted = true;
                    continue;
                }

                current.append(c);
                tokenStarted = true;
                continue;
            }

            if (Character.isWhitespace(c)) {
                if (tokenStarted) {
                    tokens.add(current.toString());
                    current.setLength(0);
                    tokenStarted = false;
                }
                continue;
            }

            if (c == '\\') {
                escapingOutside = true;
                tokenStarted = true;
                continue;
            }

            if (c == '\'') {
                inSingle = true;
                tokenStarted = true;
                continue;
            }

            if (c == '"') {
                inDouble = true;
                tokenStarted = true;
                continue;
            }

            current.append(c);
            tokenStarted = true;
        }

        if (escapingOutside) {
            current.append('\\');
        }

        if (tokenStarted) {
            tokens.add(current.toString());
        }

        return tokens;
    }

    private static final class ParsedCommand {
        private final List<String> words;
        private final Redirection stdoutRedirect;
        private final Redirection stderrRedirect;
        private final boolean background;

        private ParsedCommand(
                List<String> words,
                Redirection stdoutRedirect,
                Redirection stderrRedirect,
                boolean background) {
            this.words = words;
            this.stdoutRedirect = stdoutRedirect;
            this.stderrRedirect = stderrRedirect;
            this.background = background;
        }
    }

    private static final class Redirection {
        private final Path path;
        private final boolean append;

        private Redirection(Path path, boolean append) {
            this.path = path;
            this.append = append;
        }
    }

    private static final class BackgroundJob {
        private final long jobNumber;
        private final Process process;
        private final String commandLine;

        private BackgroundJob(long jobNumber, Process process, String commandLine) {
            this.jobNumber = jobNumber;
            this.process = process;
            this.commandLine = commandLine;
        }
    }
}