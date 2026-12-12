package iped.app.bootstrap;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.tika.io.TemporaryResources;

import iped.engine.config.LocalConfig;

/**
 * Child JVM of {@link BootstrapRunTempFolderTest}, in the style of the
 * {@code TmpDirProbe} of the bench test of 2026-12-08 (T213): it loads the
 * {@code LocalConfig.txt} given in {@code args[0]} as the processing JVM does,
 * creates temporary files with {@code File.createTempFile},
 * {@code Files.createTempFile} and the {@code TemporaryResources} of Tika, and
 * prints one {@code key=value} line per result on its standard output, which is
 * the protocol with the test.
 */
public class RunTempFolderProbe {

    public static void main(String[] args) throws Exception {
        LocalConfig localConfig = new LocalConfig();
        localConfig.processConfig(Path.of(args[0]));

        File io = File.createTempFile("probe-io-", ".tmp");
        Path nio = Files.createTempFile("probe-nio-", ".tmp");
        try (TemporaryResources resources = new TemporaryResources()) {
            print("tika", resources.createTempFile().getParent());
        }
        print("io", io.getParentFile());
        print("nio", nio.getParent());
        print("indexerTemp", localConfig.getIndexerTemp());
        print("indexTemp", localConfig.getIndexTemp());
        print("tmpdir", System.getProperty("java.io.tmpdir"));
        print("basetmpdir", System.getProperty(LocalConfig.SYS_PROP_BASE_TMPDIR));
        Files.delete(io.toPath());
        Files.delete(nio);
    }

    private static void print(String key, Object value) {
        System.out.println(key + "=" + value);
    }
}
