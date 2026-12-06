package iped.rcp.core.items;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.config.AnalysisConfig;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ExternalOpenPolicy.Decision;
import iped.utils.IOUtil;
import iped.utils.IOUtil.ExternalOpenEnum;

/**
 * Harness of the external-opening policy (task T127, inventory VW-24): the
 * {@code openWithDoubleClick} values parse as {@code AnalysisConfig} parses
 * them into the private static of {@code IOUtil}, the decisions follow
 * {@code IOUtil.isToOpenExternally} for the four policies, and the question
 * is the legacy text of {@code IOUtil.confirmOpenDialog}.
 */
class ExternalOpenPolicyTest {

    private static final List<String> VALUES = Arrays.asList("always", " ASK_ALWAYS ", "ask_if_exe", "Never", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            "", "   ", "open", null); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    @Test
    void valuesParseAsTheEngineParsesThem(@TempDir Path tmp) throws Exception {
        Field engineStatic = IOUtil.class.getDeclaredField("externalOpenConfig"); //$NON-NLS-1$
        engineStatic.setAccessible(true);
        Object saved = engineStatic.get(null);
        try {
            int n = 0;
            for (String value : VALUES) {
                // the engine keeps the previous policy for an unknown value:
                // start from its initial one, the default of the RCP
                IOUtil.setExternalOpenConfig(ExternalOpenEnum.ASK_IF_EXE);
                Path file = tmp.resolve("AnalysisConfig" + n++ + ".txt"); //$NON-NLS-1$ //$NON-NLS-2$
                Files.writeString(file, value == null ? "" : ExternalOpenPolicy.CONFIG_KEY + " = " + value + "\n", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                        StandardCharsets.UTF_8);
                new AnalysisConfig().processConfig(file);
                assertEquals(engineStatic.get(null), ExternalOpenPolicy.parse(value), "value " + value); //$NON-NLS-1$
            }
        } finally {
            engineStatic.set(null, saved);
        }
        assertEquals(ExternalOpenEnum.ASK_IF_EXE, ExternalOpenPolicy.DEFAULT);
    }

    @Test
    void decisionsFollowTheLegacyRules() throws Exception {
        assertEquals(Decision.OPEN, ExternalOpenPolicy.decide(ExternalOpenEnum.ALWAYS, "exe")); //$NON-NLS-1$
        assertEquals(Decision.OPEN, ExternalOpenPolicy.decide(ExternalOpenEnum.ALWAYS, "txt")); //$NON-NLS-1$
        assertEquals(Decision.CONFIRM, ExternalOpenPolicy.decide(ExternalOpenEnum.ASK_ALWAYS, "txt")); //$NON-NLS-1$
        assertEquals(Decision.CONFIRM, ExternalOpenPolicy.decide(ExternalOpenEnum.ASK_ALWAYS, "")); //$NON-NLS-1$
        assertEquals(Decision.CONFIRM, ExternalOpenPolicy.decide(ExternalOpenEnum.ASK_IF_EXE, "exe")); //$NON-NLS-1$
        assertEquals(Decision.CONFIRM, ExternalOpenPolicy.decide(ExternalOpenEnum.ASK_IF_EXE, "EXE")); //$NON-NLS-1$
        assertEquals(Decision.OPEN, ExternalOpenPolicy.decide(ExternalOpenEnum.ASK_IF_EXE, "txt")); //$NON-NLS-1$
        assertEquals(Decision.OPEN, ExternalOpenPolicy.decide(ExternalOpenEnum.ASK_IF_EXE, "")); //$NON-NLS-1$
        assertEquals(Decision.OPEN, ExternalOpenPolicy.decide(ExternalOpenEnum.ASK_IF_EXE, null));
        assertEquals(Decision.REFUSE, ExternalOpenPolicy.decide(ExternalOpenEnum.NEVER, "txt")); //$NON-NLS-1$
        assertEquals(Decision.REFUSE, ExternalOpenPolicy.decide(ExternalOpenEnum.NEVER, "exe")); //$NON-NLS-1$
        assertEquals(Decision.CONFIRM, ExternalOpenPolicy.decide(null, "bat"), "null policy = default"); //$NON-NLS-1$ //$NON-NLS-2$

        // the decisions that need no question match the legacy method itself
        Field engineStatic = IOUtil.class.getDeclaredField("externalOpenConfig"); //$NON-NLS-1$
        engineStatic.setAccessible(true);
        Object saved = engineStatic.get(null);
        try {
            for (ExternalOpenEnum policy : ExternalOpenEnum.values()) {
                IOUtil.setExternalOpenConfig(policy);
                for (String extension : List.of("exe", "txt", "pdf", "js", "")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
                    Decision decision = ExternalOpenPolicy.decide(policy, extension);
                    assertEquals(decision == Decision.CONFIRM, policy == ExternalOpenEnum.ASK_ALWAYS
                            || (policy == ExternalOpenEnum.ASK_IF_EXE && IOUtil.isDangerousExtension(extension)));
                    if (decision != Decision.CONFIRM) {
                        assertEquals(decision == Decision.OPEN, IOUtil.isToOpenExternally("f." + extension, extension), //$NON-NLS-1$
                                policy + " " + extension); //$NON-NLS-1$
                    }
                }
            }
        } finally {
            engineStatic.set(null, saved);
        }
    }

    @Test
    void theQuestionIsTheLegacyText() {
        String question = Messages.getString(ExternalOpenPolicy.UTILS_BUNDLE, "IOUtil.ConfirmOpening"); //$NON-NLS-1$
        String unknown = Messages.getString(ExternalOpenPolicy.UTILS_BUNDLE, "IOUtil.ConfirmOpening.Unknown"); //$NON-NLS-1$
        assumeTrue(!question.startsWith("!"), "localization folder not found"); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals(question + " \"setup.exe\" (.exe) ?", ExternalOpenPolicy.confirmationMessage("setup.exe", "exe")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        assertEquals(question + " \"blob\" (" + unknown + ") ?", ExternalOpenPolicy.confirmationMessage("blob", "")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        assertEquals(question + " \"blob\" (" + unknown + ") ?", ExternalOpenPolicy.confirmationMessage("blob", null)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        assertFalse(question.isBlank());
        assertTrue(IOUtil.isDangerousExtension("exe")); //$NON-NLS-1$
    }
}
