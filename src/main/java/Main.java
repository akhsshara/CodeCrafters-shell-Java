import java.util.Scanner;

public class Main {
    public static void main(String[] args) throws Exception {
        // ప్రాంప్ట్ ప్రింట్ చేస్తుంది ($ )
        System.out.print("$ ");

        // యూజర్ ఇచ్చిన ఇన్‌పుట్‌ను రీడ్ చేయడానికి Scanner
        Scanner scanner = new Scanner(System.in);
        String input = scanner.nextLine();

        // {command}: command not found అని ప్రింట్ చేస్తుంది
        System.out.println(input + ": command not found");
    }
}