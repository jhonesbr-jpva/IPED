package iped.app.bootstrap;

import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Entry point of the child JVM of
 * {@code SearchAppLauncherTest.theShimReadsThePropertiesGivenToItsJvm}: prints,
 * one per line in UTF-8, the command line the shim builds for the case folder
 * of its first argument, with the user's arguments that follow and the
 * arguments of this JVM ({@link SearchAppLauncher#jvmArguments()}), as
 * {@code SearchAppLauncher.main} builds it, without starting anything.
 */
public final class SearchAppLauncherProbe {

    private SearchAppLauncherProbe() {
    }

    public static void main(String[] args) {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        for (String part : SearchAppLauncher.command(new File(args[0]), Arrays.copyOfRange(args, 1, args.length),
                SearchAppLauncher.jvmArguments())) {
            out.println(part);
        }
    }
}
