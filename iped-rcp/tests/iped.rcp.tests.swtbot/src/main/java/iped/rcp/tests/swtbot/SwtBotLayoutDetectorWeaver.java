package iped.rcp.tests.swtbot;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import org.osgi.framework.hooks.weaving.WeavingHook;
import org.osgi.framework.hooks.weaving.WovenClass;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Task T145: keeps the keyboard layout detector of SWTBot 4.2 off the AWT
 * toolkit in the JVM of the workbench under test.
 *
 * <p>
 * The static initializer of {@code SWTBotPreferences} always runs
 * {@code KeyboardLayoutDetector.detectKeyboard()} (it is the default argument
 * of the {@code org.eclipse.swtbot.keyboard.layout} lookup, evaluated even when
 * the property is set), which asks {@code java.awt.im.InputContext.getInstance().getLocale()}.
 * The input context builds the AWT toolkit, and on Windows the JDK 21
 * {@code WToolkit} starts the {@code AWT-Windows} thread even under
 * {@code -Djava.awt.headless=true}: every SWTBot run would start the toolkit
 * that the probe of T145 ({@link ToolkitProbe}) must see only when the code
 * under test starts it. Headless, that locale is {@code null} anyway, and the
 * detector falls back to {@code Locale.getDefault()}.
 *
 * <p>
 * This hook, registered by {@link SwtBotHarnessActivator} before any test
 * class runs, rewrites the two calls ({@code invokestatic InputContext.getInstance},
 * {@code invokevirtual InputContext.getLocale}, six bytes) of
 * {@code detectKeyboard()} into {@code aconst_null} and five {@code nop}: the
 * method then takes the same fallback without the toolkit. The code keeps its
 * length, so no offset nor stack map frame changes. When the bytes are not the
 * expected ones (another SWTBot), the class stays as it is, and the probe
 * reports the {@code AWT-Windows} thread with {@link #outcome()}.
 */
final class SwtBotLayoutDetectorWeaver implements WeavingHook {

    private static final Logger LOGGER = LoggerFactory.getLogger(SwtBotLayoutDetectorWeaver.class);

    /** The class woven. */
    static final String TARGET = "org.eclipse.swtbot.swt.finder.utils.SWTBotPreferences$KeyboardLayoutDetector"; //$NON-NLS-1$

    private static final String METHOD = "detectKeyboard"; //$NON-NLS-1$
    private static final String METHOD_DESCRIPTOR = "()Ljava/lang/String;"; //$NON-NLS-1$
    private static final String INPUT_CONTEXT = "java/awt/im/InputContext"; //$NON-NLS-1$

    private static final int INVOKESTATIC = 0xB8;
    private static final int INVOKEVIRTUAL = 0xB6;
    private static final int ACONST_NULL = 0x01;
    private static final int NOP = 0x00;

    private static volatile String outcome = "the hook has not seen " + TARGET + " yet"; //$NON-NLS-1$ //$NON-NLS-2$

    /** What the hook did, for the messages of the probe. */
    static String outcome() {
        return outcome;
    }

    @Override
    public void weave(WovenClass woven) {
        if (!TARGET.equals(woven.getClassName())) {
            return;
        }
        try {
            woven.setBytes(patch(woven.getBytes()));
            outcome = "woven: detectKeyboard() reads no AWT input context"; //$NON-NLS-1$
            LOGGER.info("T145: {} woven, its detectKeyboard() reads no AWT input context", TARGET); //$NON-NLS-1$
        } catch (RuntimeException e) {
            outcome = "not woven: " + e.getMessage(); //$NON-NLS-1$
            LOGGER.warn("T145: {} not woven: {}", TARGET, e.getMessage()); //$NON-NLS-1$
        }
    }

    /**
     * The class file {@code bytes} with the input context calls of
     * {@code detectKeyboard()} replaced.
     *
     * @throws IllegalStateException when the class file is not the expected one
     */
    static byte[] patch(byte[] bytes) {
        ByteBuffer in = ByteBuffer.wrap(bytes);
        if (in.getInt() != 0xCAFEBABE) {
            throw new IllegalStateException("not a class file"); //$NON-NLS-1$
        }
        in.getShort(); // minor
        in.getShort(); // major
        int count = Short.toUnsignedInt(in.getShort());
        String[] utf8 = new String[count];
        int[] classNames = new int[count];
        int[] refClass = new int[count];
        int[] refNameAndType = new int[count];
        boolean[] methodRef = new boolean[count];
        int[] natName = new int[count];
        int[] natDescriptor = new int[count];
        for (int i = 1; i < count; i++) {
            int tag = Byte.toUnsignedInt(in.get());
            switch (tag) {
                case 1 -> {
                    byte[] text = new byte[Short.toUnsignedInt(in.getShort())];
                    in.get(text);
                    utf8[i] = new String(text, StandardCharsets.UTF_8);
                }
                case 3, 4 -> in.getInt();
                case 5, 6 -> {
                    in.getLong();
                    i++;
                }
                case 7 -> classNames[i] = Short.toUnsignedInt(in.getShort());
                case 8, 16, 19, 20 -> in.getShort();
                case 9, 10, 11 -> {
                    methodRef[i] = tag == 10;
                    refClass[i] = Short.toUnsignedInt(in.getShort());
                    refNameAndType[i] = Short.toUnsignedInt(in.getShort());
                }
                case 12 -> {
                    natName[i] = Short.toUnsignedInt(in.getShort());
                    natDescriptor[i] = Short.toUnsignedInt(in.getShort());
                }
                case 15 -> {
                    in.get();
                    in.getShort();
                }
                case 17, 18 -> in.getInt();
                default -> throw new IllegalStateException("unknown constant pool tag " + tag); //$NON-NLS-1$
            }
        }
        int getInstance = -1;
        int getLocale = -1;
        for (int i = 1; i < count; i++) {
            if (!methodRef[i] || !INPUT_CONTEXT.equals(utf8[classNames[refClass[i]]])) {
                continue;
            }
            String name = utf8[natName[refNameAndType[i]]];
            String descriptor = utf8[natDescriptor[refNameAndType[i]]];
            if ("getInstance".equals(name) && "()Ljava/awt/im/InputContext;".equals(descriptor)) { //$NON-NLS-1$ //$NON-NLS-2$
                getInstance = i;
            } else if ("getLocale".equals(name) && "()Ljava/util/Locale;".equals(descriptor)) { //$NON-NLS-1$ //$NON-NLS-2$
                getLocale = i;
            }
        }
        if (getInstance < 0 || getLocale < 0) {
            throw new IllegalStateException("no InputContext.getInstance and getLocale references"); //$NON-NLS-1$
        }
        in.getShort(); // access flags
        in.getShort(); // this class
        in.getShort(); // super class
        int interfaces = Short.toUnsignedInt(in.getShort());
        in.position(in.position() + 2 * interfaces);
        skipMembers(in);
        int methods = Short.toUnsignedInt(in.getShort());
        for (int m = 0; m < methods; m++) {
            in.getShort(); // access flags
            String name = utf8[Short.toUnsignedInt(in.getShort())];
            String descriptor = utf8[Short.toUnsignedInt(in.getShort())];
            int attributes = Short.toUnsignedInt(in.getShort());
            for (int a = 0; a < attributes; a++) {
                String attribute = utf8[Short.toUnsignedInt(in.getShort())];
                int length = in.getInt();
                int start = in.position();
                if (METHOD.equals(name) && METHOD_DESCRIPTOR.equals(descriptor) && "Code".equals(attribute)) { //$NON-NLS-1$
                    in.getShort(); // max stack
                    in.getShort(); // max locals
                    int codeLength = in.getInt();
                    return replace(bytes, in.position(), codeLength, getInstance, getLocale);
                }
                in.position(start + length);
            }
        }
        throw new IllegalStateException("no code of " + METHOD + METHOD_DESCRIPTOR); //$NON-NLS-1$
    }

    /** Replaces the only {@code invokestatic getInstance; invokevirtual getLocale} of the code. */
    private static byte[] replace(byte[] bytes, int code, int codeLength, int getInstance, int getLocale) {
        byte[] pattern = { (byte) INVOKESTATIC, (byte) (getInstance >> 8), (byte) getInstance, (byte) INVOKEVIRTUAL,
                (byte) (getLocale >> 8), (byte) getLocale };
        int found = -1;
        for (int i = code; i + pattern.length <= code + codeLength; i++) {
            boolean match = true;
            for (int j = 0; j < pattern.length && match; j++) {
                match = bytes[i + j] == pattern[j];
            }
            if (match) {
                if (found >= 0) {
                    throw new IllegalStateException("the input context calls appear twice in " + METHOD); //$NON-NLS-1$
                }
                found = i;
            }
        }
        if (found < 0) {
            throw new IllegalStateException("no input context calls in the code of " + METHOD); //$NON-NLS-1$
        }
        byte[] patched = bytes.clone();
        patched[found] = (byte) ACONST_NULL;
        for (int j = 1; j < pattern.length; j++) {
            patched[found + j] = (byte) NOP;
        }
        return patched;
    }

    /** Skips the fields of the class file (count, then each field with its attributes). */
    private static void skipMembers(ByteBuffer in) {
        int members = Short.toUnsignedInt(in.getShort());
        for (int m = 0; m < members; m++) {
            in.getShort();
            in.getShort();
            in.getShort();
            int attributes = Short.toUnsignedInt(in.getShort());
            for (int a = 0; a < attributes; a++) {
                in.getShort();
                int length = in.getInt();
                in.position(in.position() + length);
            }
        }
    }
}
