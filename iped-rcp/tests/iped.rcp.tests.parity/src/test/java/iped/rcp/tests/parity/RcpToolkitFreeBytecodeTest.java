package iped.rcp.tests.parity;

import static java.util.stream.Collectors.joining;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * T121 toolkit guard (spec FR-031, research R17, inventory AN-08): the RCP code
 * uses SWT/JFace only. The test reads the constant pool of every production
 * class of the reactor modules in {@link #SCANNED_MODULES} (the {@code iped.rcp.*}
 * bundles, the {@code iped.rcp.progress} plain jar and the drop-in sample) and
 * fails the build on a reference to:
 * <ol>
 * <li>a toolkit: AWT, Swing, ImageIO, JavaFX, {@code SWT_AWT} and the JDK
 * internals behind them, as a type or as a class name in a string constant
 * (reflection, e.g. {@code Class.forName("javafx.application.Platform")});
 * the headless {@code java.beans} property change types are not denied;</li>
 * <li>a legacy UI: the Swing/JavaFX UIs of {@code iped-app}, {@code iped-geo},
 * {@code iped-viewers}, {@code iped-bfac} and {@code iped-utils} and the Swing
 * libraries they bring (DockingFrames, JFreeChart, Kharon, jcalendar, the
 * IcePDF viewer, DeltaHex Swing);</li>
 * <li>an engine member that opens a Swing dialog ({@code IOUtil}'s external
 * open confirmation, the {@code IPEDSource}/{@code IPEDMultiSource}
 * constructors that ask for a missing image path);</li>
 * <li>the legacy art of iped-app by its resource path ({@code iped/app/}, with
 * or without the leading slash) in a string constant of a class outside
 * {@code iped.rcp.progress} (task T207): the RCP reads the byte-for-byte copies
 * in {@code icons/legacy/} of {@code iped.rcp.core} through
 * {@code LegacyIcons}, and only the progress window, which runs in the
 * processing JVM over {@code iped.jar}, reads that art.</li>
 * </ol>
 * A reference of the first three kinds is accepted only through an entry of
 * {@value #ALLOWLIST} (format in its header): {@code permitted} for a legacy
 * type without toolkit in its closure, {@code boundary} for the headless AWT
 * image and value API used from {@code iped/rcp/core/awt/} only (T122),
 * {@code migration:Txxx} for the debt the cited task removes. No entry accepts
 * a path of the iped-app art. The list only shrinks: an entry that matches no
 * reference fails the test, and the strict mode, the default since task T145
 * (only {@code -Diped.rcp.toolkit.strict=false} turns it off), fails it on
 * every {@code migration:} entry too: since T143 the allowlist has none, only
 * {@code permitted} and {@code boundary} entries.
 *
 * <p>
 * Wired like {@link RcpReactorLockstepTest}: it runs in the {@code test} phase
 * of every {@code mvn -f iped-rcp/pom.xml verify}, whatever {@code skipUiTests}
 * says, and on the {@code rcp.yml} CI. The scanned modules are test
 * dependencies of this module (their own dependencies excluded), so the reactor
 * builds them first and puts their jars on the test class path; run from an
 * IDE, the classes come from {@code iped-rcp/{bundles,samples}/<module>/target/classes}.
 * Test classes are never scanned (research R17 exempts the headless AWT values
 * of the harness); the fixtures below are read only by the unit tests.
 *
 * <p>
 * The reader is our own: the ASM 7.3.1 that nashorn brings does not read class
 * file version 65 (Java 21).
 */
class RcpToolkitFreeBytecodeTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(RcpToolkitFreeBytecodeTest.class);

    /** Reactor modules whose production classes are scanned (artifact ids). */
    static final List<String> SCANNED_MODULES = List.of("iped.rcp.api", "iped.rcp.core", "iped.rcp.views",
            "iped.rcp.viewers", "iped.rcp.specialized", "iped.rcp.casecreation", "iped.rcp.app", "iped.rcp.progress",
            "iped.rcp.sample.view");

    /**
     * System property of the strict mode, which rejects every
     * {@code migration:} entry: on unless set to {@code false} (task T145).
     */
    static final String STRICT_PROPERTY = "iped.rcp.toolkit.strict";

    /** Allowlist resource, next to this class. */
    static final String ALLOWLIST = "toolkit-allowlist.txt";

    private static List<ScannedClass> rcpClasses;

    @Test
    void rcpProductionClassesReferenceNoToolkitNorLegacyUi() throws IOException {
        boolean strict = strictMode();
        List<ScannedClass> classes = rcpClasses();
        Allowlist allowlist = Allowlist.load();
        LOGGER.info("Toolkit guard: {} classes, {} denied references, {} allowlist entries ({} migration), strict={}",
                classes.size(), classes.stream().mapToInt(c -> Rules.violations(c).size()).sum(),
                allowlist.entries().size(), allowlist.entries().stream().filter(Entry::isMigration).count(), strict);
        List<String> problems = Guard.check(classes, allowlist, strict);
        assertTrue(problems.isEmpty(), () -> Guard.report(problems, strict));
    }

    /** The strict mode: on by default since task T145, off only with {@code -Diped.rcp.toolkit.strict=false}. */
    static boolean strictMode() {
        return strictMode(System.getProperty(STRICT_PROPERTY));
    }

    /** The strict mode for a value of {@link #STRICT_PROPERTY}: off only for {@code false}. */
    static boolean strictMode(String value) {
        return value == null || !"false".equalsIgnoreCase(value.trim());
    }

    /** Scans the RCP modules once per JVM (the guard and a unit test read them). */
    static synchronized List<ScannedClass> rcpClasses() throws IOException {
        if (rcpClasses == null) {
            List<ScannedClass> classes = new ArrayList<>();
            for (String module : SCANNED_MODULES) {
                classes.addAll(ClassRoots.scan(module));
            }
            rcpClasses = List.copyOf(classes);
        }
        return rcpClasses;
    }

    // ------------------------------------------------------------------------
    // Constant pool reader
    // ------------------------------------------------------------------------

    /**
     * References of one class file: names of its {@code CONSTANT_Class}
     * entries, the types inside its descriptors and signatures, its field and
     * method references ({@code owner#name(descriptor)}, or
     * {@code owner#name:descriptor} for a field) and its string constants.
     */
    record ClassRefs(String name, Set<String> classes, Set<String> descriptorTypes, Set<String> members,
            Set<String> strings) {

        /** Every referenced type, by class entry or by descriptor. */
        Set<String> types() {
            Set<String> types = new TreeSet<>(classes);
            types.addAll(descriptorTypes);
            return types;
        }
    }

    /** Reads the constant pool of a class file (tags 1, 3-12 and 15-20 of Java 21). */
    static final class ConstantPoolReader {

        /**
         * A class type {@code L<internal name>;} (or {@code <} of a generic, or
         * {@code .} of an inner class signature) inside a descriptor or a
         * signature. A name needs a package, which also keeps type variables
         * such as {@code TLabel;} out.
         */
        private static final Pattern DESCRIPTOR_TYPE = Pattern
                .compile("L([^;<>.\\[/()]+(?:/[^;<>.\\[/()]+)+)(?=[;<.])");

        private ConstantPoolReader() {
        }

        static ClassRefs read(byte[] bytes) throws IOException {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
            if (in.readInt() != 0xCAFEBABE) {
                throw new IOException("not a class file (bad magic number)");
            }
            in.readUnsignedShort(); // minor_version
            int major = in.readUnsignedShort();
            int count = in.readUnsignedShort();
            int[] tags = new int[count];
            String[] utf8 = new String[count];
            int[] first = new int[count];
            int[] second = new int[count];
            for (int i = 1; i < count; i++) {
                int tag = in.readUnsignedByte();
                tags[i] = tag;
                switch (tag) {
                    // Utf8: u2 length + modified UTF-8, the DataInput encoding
                    case 1 -> utf8[i] = in.readUTF();
                    // Integer, Float
                    case 3, 4 -> in.readInt();
                    // Long, Double: take two entries of the pool
                    case 5, 6 -> {
                        in.readLong();
                        i++;
                    }
                    // Class, String, MethodType (Utf8 index); Module, Package (Utf8 index)
                    case 7, 8, 16, 19, 20 -> first[i] = in.readUnsignedShort();
                    // Fieldref, Methodref, InterfaceMethodref (class + NameAndType),
                    // NameAndType (name + descriptor), Dynamic, InvokeDynamic (bootstrap + NameAndType)
                    case 9, 10, 11, 12, 17, 18 -> {
                        first[i] = in.readUnsignedShort();
                        second[i] = in.readUnsignedShort();
                    }
                    // MethodHandle: reference kind + member reference
                    case 15 -> {
                        first[i] = in.readUnsignedByte();
                        second[i] = in.readUnsignedShort();
                    }
                    default -> throw new IOException("unknown constant pool tag " + tag + " at entry " + i
                            + " (class file version " + major + ")");
                }
            }
            in.readUnsignedShort(); // access_flags
            String name = utf8[first[in.readUnsignedShort()]]; // this_class

            Set<String> classes = new TreeSet<>();
            Set<String> descriptorTypes = new TreeSet<>();
            Set<String> members = new TreeSet<>();
            Set<String> strings = new TreeSet<>();
            for (int i = 1; i < count; i++) {
                switch (tags[i]) {
                    // every descriptor and signature of the class is a Utf8 entry:
                    // fields, methods, NameAndType, MethodType, Signature,
                    // local variable tables, annotations, record components
                    case 1 -> {
                        Matcher matcher = DESCRIPTOR_TYPE.matcher(utf8[i]);
                        while (matcher.find()) {
                            descriptorTypes.add(matcher.group(1));
                        }
                    }
                    case 7 -> {
                        String className = utf8[first[i]];
                        if (className.charAt(0) != '[') { // array names are descriptors, read above
                            classes.add(className);
                        }
                    }
                    case 8 -> strings.add(utf8[first[i]]);
                    case 9, 10, 11 -> {
                        String owner = utf8[first[first[i]]];
                        int nameAndType = second[i];
                        String separator = tags[i] == 9 ? ":" : "";
                        members.add(owner + "#" + utf8[first[nameAndType]] + separator + utf8[second[nameAndType]]);
                    }
                    default -> {
                        // numbers, NameAndType, handles, dynamic constants: their
                        // names and descriptors are Utf8 entries, read above
                    }
                }
            }
            classes.remove(name);
            descriptorTypes.remove(name);
            return new ClassRefs(name, classes, descriptorTypes, members, strings);
        }
    }

    // ------------------------------------------------------------------------
    // Deny rules
    // ------------------------------------------------------------------------

    /** Kind of a denied reference, as reported. */
    enum ViolationKind {
        TOOLKIT_TYPE("toolkit type"), LEGACY_UI_TYPE("legacy UI type"), DENIED_MEMBER("denied member"),
        TOOLKIT_STRING("toolkit class name in a string"), LEGACY_ART_STRING("iped-app art path in a string");

        private final String label;

        ViolationKind(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * A denied reference of a scanned class. The target is a type (internal
     * name), a member ({@code Owner#name(descriptor)}) or a string constant in
     * double quotes.
     */
    record Violation(String module, String className, String target, ViolationKind kind) {

        /** The top-level class: a nested class answers for its enclosing class. */
        String origin() {
            int nested = className.indexOf('$');
            return nested < 0 ? className : className.substring(0, nested);
        }
    }

    /** A class read from a scanned module. */
    record ScannedClass(String module, ClassRefs refs) {
    }

    /** What the guard denies (task T121, research R17). */
    static final class Rules {

        /** Toolkits: AWT, Swing, ImageIO (only as {@code boundary}), JavaFX, SWT_AWT and their JDK internals. */
        static final List<String> TOOLKIT_PACKAGES = List.of("java/awt/", "javax/swing/", "javax/imageio/", "javafx/",
                "com/sun/javafx/", "org/eclipse/swt/awt/", "sun/awt/", "sun/swing/");

        /** Toolkit class names in string constants (reflection). */
        static final List<String> TOOLKIT_STRINGS = List.of("javafx.", "java.awt.", "javax.swing.",
                "org.eclipse.swt.awt.");

        /**
         * Legacy UI packages: the Swing/JavaFX UIs of iped-app, iped-geo and
         * iped-bfac, all of iped-viewers, and DockingFrames, JFreeChart (and its
         * IPED extensions), Kharon, jcalendar, the IcePDF viewer and DeltaHex Swing.
         */
        static final List<String> LEGACY_UI_PACKAGES = List.of("iped/app/ui/", "iped/app/graph/",
                "iped/app/timelinegraph/", "iped/geo/impl/", "iped/geo/openstreet/", "iped/geo/googlemaps/",
                "iped/geo/webkit/", "iped/geo/kml/", "iped/geo/js/", "iped/webkit/", "iped/viewers/", "iped/bfac/ui/",
                "bibliothek/", "org/jfree/", "iped/jfextensions/", "org/kharon/", "com/toedter/", "org/icepdf/ri/",
                "org/exbin/deltahex/swing/", "org/exbin/deltahex/highlight/swing/");

        /**
         * Legacy UI classes in packages that are not denied as a whole (with
         * their nested classes). The top-level {@code iped.geo} package holds
         * both: its AWT classes are denied — {@code AbstractMapCanvas}
         * (extends {@code java.awt.Canvas}) and {@code MarkerEventListener}
         * (takes {@code java.awt.event.MouseEvent}), the only ones of the
         * package, read from the iped-geo jar on 2026-12-01 —, while
         * {@code MapSelectionListener}, {@code MarkerCheckBoxListener},
         * {@code iped.geo.localization} and {@code iped.geo.parsers} use no
         * toolkit and stay allowed. The Swing {@code ProgressFrame} of the
         * processing JVM is denied too: the SWT progress window replaces it.
         */
        static final List<String> LEGACY_UI_CLASSES = List.of("iped/bfac/BfacDialog", "iped/bfac/BfacBackendSync",
                "iped/bfac/SubmissionWorker", "iped/utils/SelectImagePathWithDialog", "iped/utils/IconUtil",
                "iped/utils/QualityIcon", "iped/utils/UiUtil", "iped/utils/SpinnerDialog",
                "iped/geo/AbstractMapCanvas", "iped/geo/MarkerEventListener",
                "iped/app/processing/ui/ProgressFrame");

        /**
         * Members that open Swing dialogs: {@code Owner#name} denies every
         * descriptor, {@code Owner#name(descriptor)} only that one. The RCP opens
         * cases with {@code IPEDSource(File, IndexWriter, boolean)}, which is not
         * denied. {@code IndexItem#checkIfExistsAndAsk} asks for a moved data
         * source container with {@code SelectImagePathWithDialog}: the case
         * session checks the containers and asks in SWT itself (task T125).
         */
        static final List<String> DENIED_MEMBERS = List.of("iped/utils/IOUtil#isToOpenExternally",
                "iped/utils/IOUtil#confirmOpenDialog", "iped/engine/data/IPEDSource#<init>(Ljava/io/File;)V",
                "iped/engine/data/IPEDSource#<init>(Ljava/io/File;Lorg/apache/lucene/index/IndexWriter;)V",
                "iped/engine/data/IPEDMultiSource#<init>(Ljava/io/File;)V",
                "iped/engine/task/index/IndexItem#checkIfExistsAndAsk");

        /**
         * The resource folder of the iped-app art (task T207), denied in a
         * string constant with or without the leading slash, also inside the
         * recipe of a string concatenation (the recipe of
         * {@code "/iped/app/ui/" + name + ".png"} holds it). The RCP reads the
         * copies in {@code icons/legacy/} of {@code iped.rcp.core} through
         * {@code LegacyIcons}.
         */
        static final String LEGACY_ART_PATH = "iped/app/";

        /**
         * The module that may name the iped-app art: the progress window runs
         * in the processing JVM and reads the {@code icon/} art of
         * {@code iped.jar} ({@code ProgressWindow}).
         */
        static final String LEGACY_ART_MODULE = "iped.rcp.progress";

        private Rules() {
        }

        static boolean isToolkitType(String type) {
            return TOOLKIT_PACKAGES.stream().anyMatch(type::startsWith);
        }

        static boolean isLegacyUiType(String type) {
            return LEGACY_UI_PACKAGES.stream().anyMatch(type::startsWith)
                    || LEGACY_UI_CLASSES.stream().anyMatch(denied -> Patterns.typeMatches(denied, type));
        }

        static boolean isDeniedMember(String member) {
            return DENIED_MEMBERS.stream().anyMatch(denied -> Patterns.memberMatches(denied, member));
        }

        static boolean isToolkitString(String value) {
            return TOOLKIT_STRINGS.stream().anyMatch(value::startsWith);
        }

        /** A string constant naming the iped-app art, in a class of a module other than the progress window. */
        static boolean isLegacyArtString(String module, String value) {
            return !LEGACY_ART_MODULE.equals(module) && value.contains(LEGACY_ART_PATH);
        }

        /**
         * A string constant as reported: the argument tags of a string
         * concatenation recipe (U+0001 and U+0002) written as Java escapes, so
         * that the report keeps no control character.
         */
        static String printable(String value) {
            return '"' + value.replace(String.valueOf((char) 1), "\\u0001").replace(String.valueOf((char) 2), "\\u0002")
                    + '"';
        }

        static List<Violation> violations(ScannedClass scanned) {
            ClassRefs refs = scanned.refs();
            List<Violation> violations = new ArrayList<>();
            for (String type : refs.types()) {
                if (isToolkitType(type)) {
                    violations.add(new Violation(scanned.module(), refs.name(), type, ViolationKind.TOOLKIT_TYPE));
                } else if (isLegacyUiType(type)) {
                    violations.add(new Violation(scanned.module(), refs.name(), type, ViolationKind.LEGACY_UI_TYPE));
                }
            }
            for (String member : refs.members()) {
                if (isDeniedMember(member)) {
                    violations.add(new Violation(scanned.module(), refs.name(), member, ViolationKind.DENIED_MEMBER));
                }
            }
            for (String value : refs.strings()) {
                if (isToolkitString(value)) {
                    violations.add(new Violation(scanned.module(), refs.name(), '"' + value + '"',
                            ViolationKind.TOOLKIT_STRING));
                }
                if (isLegacyArtString(scanned.module(), value)) {
                    violations.add(new Violation(scanned.module(), refs.name(), printable(value),
                            ViolationKind.LEGACY_ART_STRING));
                }
            }
            return violations;
        }
    }

    /** Matching of class, package and member patterns over internal names. */
    static final class Patterns {

        private Patterns() {
        }

        /**
         * {@code a/b/**}: the package and its subpackages; {@code a/b/*}: the
         * classes of the package; otherwise one class with its nested classes.
         */
        static boolean typeMatches(String pattern, String type) {
            if (pattern.endsWith("/**")) {
                return type.startsWith(pattern.substring(0, pattern.length() - 2));
            }
            if (pattern.endsWith("/*")) {
                String pkg = pattern.substring(0, pattern.length() - 1);
                return type.startsWith(pkg) && type.indexOf('/', pkg.length()) < 0;
            }
            return type.equals(pattern) || type.startsWith(pattern + "$");
        }

        /** {@code Owner#name} matches every descriptor; with a descriptor, only that one. */
        static boolean memberMatches(String pattern, String member) {
            if (pattern.indexOf('(') >= 0 || pattern.indexOf(':') >= 0) {
                return member.equals(pattern);
            }
            return member.startsWith(pattern + "(") || member.startsWith(pattern + ":");
        }
    }

    // ------------------------------------------------------------------------
    // Allowlist
    // ------------------------------------------------------------------------

    /** One allowlist line: {@code <origin> -> <target> ; <reason> ; <kind>}. */
    record Entry(int line, String origin, String target, String reason, String kind) {

        private static final String NAME = "[A-Za-z_$][A-Za-z0-9_$]*";
        private static final String TYPE = NAME + "(?:/" + NAME + ")*";
        /** A class, or a package with {@code /*} or {@code /**}: every origin, and the type targets. */
        private static final Pattern TYPE_OR_PACKAGE = Pattern.compile(TYPE + "(?:/\\*\\*?)?");
        /** A JVM field type: primitive, {@code L<internal name>;} or array of either. */
        private static final String FIELD_TYPE = "\\[*(?:[BCDFIJSZ]|L" + TYPE + ";)";
        /**
         * {@code Owner#name}, {@code Owner#name(descriptor)} of a method or
         * {@code Owner#name:descriptor} of a field, as the reader writes them.
         */
        private static final Pattern MEMBER_TARGET = Pattern.compile(TYPE + "#(?:" + NAME + "|<init>|<clinit>)(?:\\((?:"
                + FIELD_TYPE + ")*\\)(?:" + FIELD_TYPE + "|V)|:" + FIELD_TYPE + ")?");
        private static final Pattern STRING_TARGET = Pattern.compile("\"[^\"]*\"");
        private static final Pattern KIND = Pattern.compile("permitted|boundary|migration:T\\d{3}");
        private static final String BOUNDARY_PACKAGE = "iped/rcp/core/awt/";

        boolean isMigration() {
            return kind.startsWith("migration:");
        }

        boolean matches(Violation violation) {
            return Patterns.typeMatches(origin, violation.origin()) && targetMatches(violation);
        }

        private boolean targetMatches(Violation violation) {
            if (violation.kind() == ViolationKind.LEGACY_ART_STRING) {
                // no entry accepts the iped-app art, not even * (T207)
                return false;
            }
            if (target.equals("*")) {
                return true;
            }
            return switch (violation.kind()) {
                case TOOLKIT_STRING -> target.equals(violation.target());
                case DENIED_MEMBER -> isMember() && Patterns.memberMatches(target, violation.target());
                case TOOLKIT_TYPE, LEGACY_UI_TYPE -> TYPE_OR_PACKAGE.matcher(target).matches()
                        && Patterns.typeMatches(target, violation.target());
                case LEGACY_ART_STRING -> false;
            };
        }

        private boolean isMember() {
            return target.indexOf('#') >= 0;
        }

        /** Returns why the entry is invalid, or null. */
        String validate() {
            if (!TYPE_OR_PACKAGE.matcher(origin).matches()) {
                return "origin must be a class or a package as an internal name (a/b/C, a/b/* or a/b/**)";
            }
            if (origin.indexOf('$') >= 0) {
                // a violation is matched by its top-level class, so this entry could never match
                return "origin must be a top-level class or a package: a nested class answers for its"
                        + " top-level class";
            }
            boolean anyTarget = target.equals("*");
            boolean typeTarget = TYPE_OR_PACKAGE.matcher(target).matches();
            boolean memberTarget = MEMBER_TARGET.matcher(target).matches();
            boolean stringTarget = STRING_TARGET.matcher(target).matches();
            if (!anyTarget && !typeTarget && !memberTarget && !stringTarget) {
                return "target must be *, a class or a package (a/b/C, a/b/*, a/b/**), a member (Owner#name,"
                        + " Owner#name(descriptor) or Owner#name:descriptor) or a string constant in double quotes";
            }
            if (reason.isEmpty()) {
                return "reason missing";
            }
            if (!KIND.matcher(kind).matches()) {
                return "kind must be permitted, boundary or migration:Txxx";
            }
            if (memberTarget && !isMigration()) {
                // a member target only matches the denied members, which open Swing dialogs: accepting
                // one for good would bypass the ratchet, since the strict mode only rejects migration:
                return "only a migration entry names a member: the denied members open Swing dialogs,"
                        + " which no permitted or boundary entry accepts";
            }
            if (kind.equals("permitted")) {
                if (anyTarget || stringTarget || target.endsWith("*") || Rules.isToolkitType(target)) {
                    return "a permitted entry names one legacy type without toolkit in its closure,"
                            + " never a toolkit one (javax/imageio only as boundary)";
                }
            }
            if (kind.equals("boundary")) {
                if (!origin.startsWith(BOUNDARY_PACKAGE)) {
                    return "boundary entries are only for origins in " + BOUNDARY_PACKAGE + " (T122)";
                }
                if (anyTarget) {
                    return "a boundary entry names what it accepts (a class, a package or a string), not *";
                }
            }
            return null;
        }

        @Override
        public String toString() {
            return "line " + line + ": " + origin + " -> " + target + " ; " + kind;
        }
    }

    /** The parsed allowlist and its format errors. */
    record Allowlist(List<Entry> entries, List<String> errors) {

        static Allowlist load() throws IOException {
            try (InputStream in = RcpToolkitFreeBytecodeTest.class.getResourceAsStream(ALLOWLIST)) {
                if (in == null) {
                    return fail(ALLOWLIST + " not found next to " + RcpToolkitFreeBytecodeTest.class.getName());
                }
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                return parse(text.lines().toList());
            }
        }

        static Allowlist parse(List<String> lines) {
            List<Entry> entries = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < lines.size(); i++) {
                int number = i + 1;
                String line = lines.get(i).strip();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                // reason and kind are the last two fields: the target may hold ';'
                // (member descriptors such as (Ljava/io/File;)V), the reason never does
                int kindStart = line.lastIndexOf(';');
                int reasonStart = kindStart <= 0 ? -1 : line.lastIndexOf(';', kindStart - 1);
                String[] ends = reasonStart < 0 ? new String[0] : line.substring(0, reasonStart).split("->", -1);
                String target = ends.length == 2 ? ends[1].strip() : "";
                if (ends.length != 2 || (target.indexOf(';') >= 0 && target.indexOf('#') < 0)) {
                    errors.add("allowlist line " + number + ": expected '<origin> -> <target> ; <reason> ; <kind>'"
                            + " (no ';' in the reason; in the target only inside a member descriptor): " + line);
                    continue;
                }
                Entry entry = new Entry(number, ends[0].strip(), target,
                        line.substring(reasonStart + 1, kindStart).strip(), line.substring(kindStart + 1).strip());
                String error = entry.validate();
                if (error != null) {
                    errors.add("allowlist line " + number + ": " + error + ": " + line);
                } else if (!seen.add(entry.origin() + " -> " + entry.target())) {
                    errors.add("allowlist line " + number + ": duplicates an earlier entry: " + line);
                } else {
                    entries.add(entry);
                }
            }
            return new Allowlist(List.copyOf(entries), List.copyOf(errors));
        }
    }

    // ------------------------------------------------------------------------
    // Guard
    // ------------------------------------------------------------------------

    /** Applies the rules and the allowlist to the scanned classes. */
    static final class Guard {

        private Guard() {
        }

        /**
         * Returns the problems: allowlist format errors, denied references
         * without entry and paths of the iped-app art (one problem per class
         * each), entries that match no reference and, in strict mode, every
         * {@code migration:} entry.
         */
        static List<String> check(List<ScannedClass> classes, Allowlist allowlist, boolean strict) {
            List<String> problems = new ArrayList<>(allowlist.errors());
            Set<Entry> used = new HashSet<>();
            Map<String, List<Violation>> unlisted = new TreeMap<>();
            Map<String, List<Violation>> legacyArt = new TreeMap<>();
            int violations = 0;
            for (ScannedClass scanned : classes) {
                for (Violation violation : Rules.violations(scanned)) {
                    violations++;
                    if (violation.kind() == ViolationKind.LEGACY_ART_STRING) {
                        legacyArt.computeIfAbsent(violation.className(), k -> new ArrayList<>()).add(violation);
                        continue;
                    }
                    List<Entry> matching = allowlist.entries().stream().filter(e -> e.matches(violation)).toList();
                    if (matching.isEmpty()) {
                        unlisted.computeIfAbsent(violation.className(), k -> new ArrayList<>()).add(violation);
                    }
                    used.addAll(matching);
                }
            }
            unlisted.forEach((className, list) -> problems.add("denied references without allowlist entry in "
                    + className + " [" + list.get(0).module() + "]: "
                    + list.stream().map(v -> v.target() + " (" + v.kind() + ")").collect(joining(", "))));
            legacyArt.forEach((className, list) -> problems.add("iped-app art named by path outside "
                    + Rules.LEGACY_ART_MODULE + " in " + className + " [" + list.get(0).module() + "]: "
                    + list.stream().map(v -> v.target() + " (" + v.kind() + ")").collect(joining(", "))
                    + ": read its copy in icons/legacy/ of iped.rcp.core through LegacyIcons (T207);"
                    + " no allowlist entry accepts it"));
            for (Entry entry : allowlist.entries()) {
                if (!used.contains(entry)) {
                    problems.add("allowlist entry matches no reference, delete it (the list only shrinks): " + entry);
                }
            }
            if (strict) {
                for (Entry entry : allowlist.entries()) {
                    if (entry.isMigration()) {
                        problems.add("strict mode (the default since T145; -D" + STRICT_PROPERTY
                                + "=false turns it off) rejects the migration entry: " + entry);
                    }
                }
            }
            LOGGER.debug("Toolkit guard: {} classes, {} denied references, {} allowlist entries, strict={}",
                    classes.size(), violations, allowlist.entries().size(), strict);
            return problems;
        }

        static String report(List<String> problems, boolean strict) {
            return "RCP toolkit guard (T121, FR-031" + (strict ? ", strict mode" : "") + "): " + problems.size()
                    + " problem(s)\n - " + String.join("\n - ", problems)
                    + "\nWrite the code with SWT/JFace (FR-031) or, for an accepted reference, add an entry to"
                    + " iped-rcp/tests/iped.rcp.tests.parity/src/test/resources/iped/rcp/tests/parity/" + ALLOWLIST
                    + " (format in its header); delete the entries whose reference is gone"
                    + (strict ? "; a migration entry goes away with the task it cites." : ".");
        }
    }

    // ------------------------------------------------------------------------
    // Class roots of the scanned modules
    // ------------------------------------------------------------------------

    /** Finds and reads the production classes of a reactor module. */
    static final class ClassRoots {

        private ClassRoots() {
        }

        static List<ScannedClass> scan(String module) throws IOException {
            Path root = locate(module);
            List<ScannedClass> classes = new ArrayList<>();
            if (Files.isDirectory(root)) {
                try (Stream<Path> files = Files.walk(root)) {
                    for (Path file : files.filter(f -> f.toString().endsWith(".class")).sorted().toList()) {
                        String relative = root.relativize(file).toString().replace(File.separatorChar, '/');
                        if (!relative.startsWith("META-INF/")) {
                            classes.add(new ScannedClass(module, ConstantPoolReader.read(Files.readAllBytes(file))));
                        }
                    }
                }
            } else {
                try (ZipFile zip = new ZipFile(root.toFile())) {
                    List<String> names = new ArrayList<>();
                    for (ZipEntry entry : Collections.list(zip.entries())) {
                        if (entry.getName().endsWith(".class") && !entry.getName().startsWith("META-INF/")) {
                            names.add(entry.getName());
                        }
                    }
                    Collections.sort(names);
                    for (String name : names) {
                        try (InputStream in = zip.getInputStream(zip.getEntry(name))) {
                            classes.add(new ScannedClass(module, ConstantPoolReader.read(in.readAllBytes())));
                        }
                    }
                }
            }
            if (classes.isEmpty()) {
                fail("no class found for " + module + " in " + root);
            }
            LOGGER.info("Toolkit guard: {} classes of {} read from {}", classes.size(), module, root);
            return classes;
        }

        /**
         * The module's jar (or {@code target/classes}) on the test class path
         * (surefire puts it in {@code java.class.path}), else, as in an IDE run,
         * {@code iped-rcp/{bundles,samples}/<module>/target/classes} of the
         * source tree.
         */
        static Path locate(String module) {
            Path sourceRoot = findSourceRoot();
            for (String property : List.of("java.class.path", "surefire.test.class.path")) {
                String classPath = System.getProperty(property);
                if (classPath == null) {
                    continue;
                }
                for (String element : classPath.split(Pattern.quote(File.pathSeparator))) {
                    if (element.isBlank()) {
                        continue;
                    }
                    Path path = Path.of(element);
                    Path fileName = path.getFileName();
                    String name = fileName == null ? "" : fileName.toString();
                    if (name.startsWith(module + "-") && name.endsWith(".jar") && Files.isRegularFile(path)) {
                        return warnIfOutsideSourceTree(module, path, sourceRoot);
                    }
                    if (path.endsWith(Path.of(module, "target", "classes")) && Files.isDirectory(path)) {
                        return warnIfOutsideSourceTree(module, path, sourceRoot);
                    }
                }
            }
            if (sourceRoot != null) {
                for (String parent : List.of("bundles", "samples")) {
                    Path classes = sourceRoot.resolve(Path.of("iped-rcp", parent, module, "target", "classes"));
                    if (Files.isDirectory(classes)) {
                        return classes;
                    }
                }
            }
            return fail("classes of " + module + " found neither on the test class path nor in"
                    + " iped-rcp/{bundles,samples}/" + module + "/target/classes:"
                    + " build the RCP reactor (mvn -f iped-rcp/pom.xml clean verify)");
        }

        /**
         * A {@code -pl} run of this module resolves the scanned modules from the
         * local repository: the guard then reads the jars of the last install,
         * not the classes of the sources next to the allowlist, and its verdict
         * can be stale either way. Says so in the build log.
         */
        private static Path warnIfOutsideSourceTree(String module, Path classes, Path sourceRoot) {
            if (sourceRoot != null && !classes.toAbsolutePath().normalize().startsWith(sourceRoot.normalize())) {
                LOGGER.warn("Toolkit guard: the classes of {} come from {}, outside the source tree {}: they are"
                        + " the last installed ones, not those of these sources; run the whole reactor"
                        + " (mvn -f iped-rcp/pom.xml clean verify)", module, classes, sourceRoot);
            }
            return classes;
        }

        /** Walks up from the working directory to the folder holding both poms. */
        private static Path findSourceRoot() {
            Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath();
            while (base != null) {
                if (Files.isRegularFile(base.resolve("pom.xml"))
                        && Files.isRegularFile(base.resolve("iped-rcp/pom.xml"))) {
                    return base;
                }
                base = base.getParent();
            }
            return null;
        }
    }

    // ------------------------------------------------------------------------
    // Unit tests of the reader and of the guard
    // ------------------------------------------------------------------------

    private static ClassRefs readFixture(Class<?> fixture) throws IOException {
        String resource = fixture.getName().substring(fixture.getPackageName().length() + 1) + ".class";
        try (InputStream in = fixture.getResourceAsStream(resource)) {
            assertTrue(in != null, () -> resource + " not found");
            return ConstantPoolReader.read(in.readAllBytes());
        }
    }

    private static ScannedClass scannedFixture(Class<?> fixture) throws IOException {
        return new ScannedClass("fixture", readFixture(fixture));
    }

    /** Internal name of the fixtures' top-level class, the origin of their references. */
    private static final String FIXTURE_ORIGIN = RcpToolkitFreeBytecodeTest.class.getName().replace('.', '/');

    @Nested
    class Reader {

        @Test
        void readsClassReferences() throws IOException {
            ClassRefs refs = readFixture(SwingFixture.class);
            assertEquals(FIXTURE_ORIGIN + "$SwingFixture", refs.name());
            assertTrue(refs.classes().contains("javax/swing/JPanel"), refs::toString);
        }

        @Test
        void readsTypesOfDescriptorsAndSignatures() throws IOException {
            ClassRefs refs = readFixture(DescriptorFixture.class);
            // method descriptor (Ljava/awt/Color;)V and field signature Ljava/util/List<Ljava/awt/Point;>;
            assertTrue(refs.descriptorTypes().contains("java/awt/Color"), refs::toString);
            assertTrue(refs.descriptorTypes().contains("java/awt/Point"), refs::toString);
            // no class entry names them: only the descriptor scan finds them
            assertFalse(refs.classes().contains("java/awt/Color"), refs::toString);
            assertFalse(refs.classes().contains("java/awt/Point"), refs::toString);
        }

        @Test
        void readsStringConstants() throws IOException {
            ClassRefs refs = readFixture(ReflectionFixture.class);
            assertTrue(refs.strings().contains("javafx.application.Platform"), refs::toString);
            assertFalse(refs.types().stream().anyMatch(t -> t.startsWith("javafx/")), refs::toString);
        }

        @Test
        void readsMemberReferences() throws IOException {
            ClassRefs refs = readFixture(MemberFixture.class);
            assertTrue(refs.members().contains("iped/engine/data/IPEDSource#<init>(Ljava/io/File;)V"), refs::toString);
            assertTrue(refs.members().contains(
                    "iped/engine/data/IPEDSource#<init>(Ljava/io/File;Lorg/apache/lucene/index/IndexWriter;Z)V"),
                    refs::toString);
        }

        @Test
        void readsEntriesAfterLongDoubleAndDynamicConstants() throws IOException {
            ClassRefs refs = readFixture(ConstantsFixture.class);
            String requireNonNull = "java/util/Objects#requireNonNull(Ljava/lang/Object;)Ljava/lang/Object;";
            assertTrue(refs.members().contains(requireNonNull), refs::toString);
            assertTrue(refs.members().stream()
                    .anyMatch(m -> m.startsWith("java/lang/invoke/LambdaMetafactory#metafactory(")), refs::toString);
            assertTrue(refs.members().contains(FIXTURE_ORIGIN + "$ConstantsFixture#RATIO:D"), refs::toString);
        }

        @Test
        void rejectsUnknownConstantTags() {
            // magic, version 0.65, two entries, tag 2 (unused by the class file format)
            byte[] bytes = { (byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0, 0, 65, 0, 2, 2 };
            IOException error = assertThrows(IOException.class, () -> ConstantPoolReader.read(bytes));
            assertTrue(error.getMessage().contains("unknown constant pool tag 2"), error.getMessage());
        }
    }

    @Nested
    class Checks {

        private final Allowlist none = Allowlist.parse(List.of());

        @Test
        void swingReferenceWithoutEntryFailsNamingClassAndReference() throws IOException {
            List<String> problems = Guard.check(List.of(scannedFixture(SwingFixture.class)), none, false);
            assertEquals(1, problems.size(), problems::toString);
            assertTrue(problems.get(0).contains(FIXTURE_ORIGIN + "$SwingFixture"), problems::toString);
            assertTrue(problems.get(0).contains("javax/swing/JPanel (toolkit type)"), problems::toString);
        }

        @Test
        void javafxStringAndDialogMembersAreDenied() throws IOException {
            List<String> problems = Guard.check(
                    List.of(scannedFixture(ReflectionFixture.class), scannedFixture(MemberFixture.class)), none, false);
            String all = String.join("\n", problems);
            assertTrue(all.contains("\"javafx.application.Platform\" (toolkit class name in a string)"), all);
            assertTrue(all.contains("iped/engine/data/IPEDSource#<init>(Ljava/io/File;)V (denied member)"), all);
            // the constructor the RCP uses does not ask for the image path
            assertFalse(all.contains("IndexWriter;Z)V"), all);
        }

        /**
         * Task T125: the engine method that asks for a moved data source
         * container by the Swing {@code SelectImagePathWithDialog} is denied,
         * whatever the descriptor; the RCP checks the containers and asks in SWT
         * itself ({@code MovedDataSources}), and the legacy dialog class stays
         * denied as legacy UI.
         */
        @Test
        void theEngineQuestionAboutAMovedContainerIsDenied() throws IOException {
            List<String> problems = Guard.check(List.of(scannedFixture(MovedContainerFixture.class)), none, false);
            String all = String.join("\n", problems);
            assertTrue(all.contains("iped/engine/task/index/IndexItem#checkIfExistsAndAsk"
                    + "(Liped/utils/SeekableInputStreamFactory;Ljava/io/File;)V (denied member)"), all);
            assertTrue(Rules.isDeniedMember("iped/engine/task/index/IndexItem#checkIfExistsAndAsk(LX;)V"));
            assertTrue(Rules.isLegacyUiType("iped/utils/SelectImagePathWithDialog"));
            // the item constants the check reads are not members of the denial
            assertFalse(Rules.isDeniedMember("iped/engine/task/index/IndexItem#getItem"
                    + "(Lorg/apache/lucene/document/Document;Liped/engine/data/IPEDSource;Z)Liped/engine/data/Item;"));
        }

        @Test
        void descriptorOnlyReferencesAreDenied() throws IOException {
            List<String> problems = Guard.check(List.of(scannedFixture(DescriptorFixture.class)), none, false);
            String all = String.join("\n", problems);
            assertTrue(all.contains("java/awt/Color (toolkit type)") && all.contains("java/awt/Point (toolkit type)"),
                    all);
        }

        @Test
        void propertyChangeTypesAreNotDenied() throws IOException {
            assertEquals(List.of(), Rules.violations(scannedFixture(BeansFixture.class)));
        }

        /**
         * Rules added on 2026-12-01 (review of the T121 wave): the AWT classes
         * of the top-level {@code iped.geo} package and the Swing
         * {@code ProgressFrame} of the processing JVM are legacy UI; the
         * toolkit-free classes next to them are not. iped-geo is not on this
         * module's class path, so the references are given by name.
         */
        @Test
        void topLevelGeoAwtClassesAndTheProcessingProgressFrameAreDenied() {
            for (String denied : List.of("iped/geo/AbstractMapCanvas", "iped/geo/AbstractMapCanvas$1",
                    "iped/geo/MarkerEventListener", "iped/app/processing/ui/ProgressFrame",
                    "iped/app/processing/ui/ProgressFrame$2")) {
                assertTrue(Rules.isLegacyUiType(denied), denied);
            }
            for (String allowed : List.of("iped/geo/MapSelectionListener", "iped/geo/MarkerCheckBoxListener",
                    "iped/geo/localization/Messages", "iped/geo/parsers/GeofileParser",
                    "iped/geo/AbstractMapCanvasFactory", "iped/app/processing/ui/ProgressConsole",
                    "iped/app/processing/ui/ProgressUiChooser", "iped/app/processing/ui/SwtProgressBridge")) {
                assertFalse(Rules.isLegacyUiType(allowed), allowed);
            }
            // through the guard: a class naming them without an entry fails, naming the class and each reference
            ClassRefs refs = new ClassRefs("iped/rcp/specialized/parts/SwtMapPart",
                    Set.of("iped/geo/AbstractMapCanvas", "iped/app/processing/ui/ProgressFrame"),
                    Set.of("iped/geo/MarkerEventListener"), Set.of(), Set.of());
            List<String> problems = Guard.check(List.of(new ScannedClass("fixture", refs)), none, false);
            assertEquals(1, problems.size(), problems::toString);
            String problem = problems.get(0);
            assertTrue(problem.contains("iped/rcp/specialized/parts/SwtMapPart")
                    && problem.contains("iped/geo/AbstractMapCanvas (legacy UI type)")
                    && problem.contains("iped/geo/MarkerEventListener (legacy UI type)")
                    && problem.contains("iped/app/processing/ui/ProgressFrame (legacy UI type)"), problem);
        }

        /**
         * Task T207: the path of the iped-app art in a string constant, with
         * or without the leading slash and inside the recipe of a string
         * concatenation, is denied outside {@code iped.rcp.progress}, whatever
         * the allowlist says (entries that could only cover it match no
         * reference); a dotted class name or the module name are no path, and
         * the progress window of the processing JVM keeps naming the art.
         */
        @Test
        void ipedAppArtPathsAreDeniedOutsideTheProgressWindow() throws IOException {
            ScannedClass scanned = scannedFixture(LegacyArtFixture.class);
            List<String> targets = Rules.violations(scanned).stream()
                    .filter(v -> v.kind() == ViolationKind.LEGACY_ART_STRING).map(Violation::target).sorted()
                    .toList();
            assertEquals(3, targets.size(), targets::toString);
            assertTrue(targets.contains("\"/iped/app/ui/time.png\""), targets::toString);
            assertTrue(targets.contains("\"iped/app/icon/search16.png\""), targets::toString);
            // the concatenation: its recipe (or, compiled inline, its first constant)
            assertTrue(targets.stream().anyMatch(t -> t.startsWith("\"/iped/app/ui/") && !t.contains("time.png")),
                    targets::toString);
            assertTrue(targets.stream().noneMatch(t -> t.indexOf(1) >= 0 || t.indexOf(2) >= 0),
                    "control characters of a recipe are escaped: " + targets);
            assertEquals(List.of(), Rules.violations(new ScannedClass(Rules.LEGACY_ART_MODULE, scanned.refs())),
                    "the progress window reads the art of iped.jar");

            Allowlist entries = Allowlist.parse(List.of(FIXTURE_ORIGIN + " -> * ; fixture ; migration:T999",
                    FIXTURE_ORIGIN + " -> \"/iped/app/ui/time.png\" ; fixture ; migration:T998"));
            assertEquals(List.of(), entries.errors());
            List<String> problems = Guard.check(List.of(scanned), entries, false);
            assertEquals(3, problems.size(), problems::toString);
            String art = problems.stream().filter(p -> p.startsWith("iped-app art named by path")).findFirst()
                    .orElseThrow(() -> new AssertionError(problems.toString()));
            assertTrue(art.contains(FIXTURE_ORIGIN + "$LegacyArtFixture")
                    && art.contains("\"/iped/app/ui/time.png\" (iped-app art path in a string)")
                    && art.contains("LegacyIcons"), art);
            assertEquals(2, problems.stream().filter(p -> p.contains("matches no reference")).count(),
                    problems::toString);
        }

        @Test
        void entriesCoverTheirReferences() throws IOException {
            Allowlist allowlist = Allowlist.parse(List.of(
                    FIXTURE_ORIGIN + " -> javax/swing/JPanel ; fixture ; migration:T999",
                    "iped/rcp/tests/** -> \"javafx.application.Platform\" ; fixture ; migration:T998",
                    FIXTURE_ORIGIN + " -> iped/engine/data/IPEDSource#<init> ; fixture ; migration:T997"));
            assertEquals(List.of(), allowlist.errors());
            List<String> problems = Guard.check(List.of(scannedFixture(SwingFixture.class),
                    scannedFixture(ReflectionFixture.class), scannedFixture(MemberFixture.class)), allowlist, false);
            assertEquals(List.of(), problems);
        }

        @Test
        void memberTargetsKeepTheSemicolonsOfTheirDescriptor() throws IOException {
            String member = "iped/engine/data/IPEDSource#<init>(Ljava/io/File;)V";
            Allowlist allowlist = Allowlist
                    .parse(List.of(FIXTURE_ORIGIN + " -> " + member + " ; fixture ; migration:T997"));
            assertEquals(List.of(), allowlist.errors());
            assertEquals(member, allowlist.entries().get(0).target());
            assertEquals(List.of(), Guard.check(List.of(scannedFixture(MemberFixture.class)), allowlist, false));
            // a ';' in the reason still fails: the target is then no member descriptor
            Allowlist semicolonInReason = Allowlist
                    .parse(List.of(FIXTURE_ORIGIN + " -> " + member + " ; a; b ; migration:T997"));
            assertEquals(1, semicolonInReason.errors().size(), semicolonInReason.errors()::toString);
            assertTrue(semicolonInReason.entries().isEmpty());
        }

        @Test
        void obsoleteEntryFailsNamingIt() throws IOException {
            Allowlist allowlist = Allowlist.parse(List.of(
                    FIXTURE_ORIGIN + " -> javax/swing/JPanel ; fixture ; migration:T999",
                    "iped/rcp/views/Gone -> java/awt/Color ; reference already removed ; migration:T122"));
            List<String> problems = Guard.check(List.of(scannedFixture(SwingFixture.class)), allowlist, false);
            assertEquals(1, problems.size(), problems::toString);
            assertTrue(problems.get(0).contains("matches no reference")
                    && problems.get(0).contains("line 2: iped/rcp/views/Gone -> java/awt/Color ; migration:T122"),
                    problems::toString);
        }

        @Test
        void theStrictModeIsTheDefaultSinceT145() {
            assertTrue(strictMode(null), "no property: strict");
            assertTrue(strictMode("true"), "true: strict");
            assertTrue(strictMode(" TRUE "), "TRUE: strict");
            assertTrue(strictMode(""), "an empty value is not false: strict");
            assertFalse(strictMode("false"), "only false turns it off");
            assertFalse(strictMode("False"), "only false turns it off, in any case");
        }

        @Test
        void strictModeRejectsMigrationEntries() throws IOException {
            Allowlist allowlist = Allowlist.parse(List.of(
                    FIXTURE_ORIGIN + " -> * ; fixture ; migration:T999"));
            List<ScannedClass> classes = List.of(scannedFixture(SwingFixture.class));
            assertEquals(List.of(), Guard.check(classes, allowlist, false));
            List<String> problems = Guard.check(classes, allowlist, true);
            assertEquals(1, problems.size(), problems::toString);
            assertTrue(problems.get(0).contains("strict mode") && problems.get(0).contains("migration:T999"),
                    problems::toString);
        }

        @Test
        void strictModeListsExactlyTheMigrationEntriesOfTheAllowlist() throws IOException {
            Allowlist allowlist = Allowlist.load();
            List<String> relaxed = Guard.check(rcpClasses(), allowlist, false);
            List<String> strictOnly = new ArrayList<>(Guard.check(rcpClasses(), allowlist, true));
            strictOnly.removeAll(relaxed);
            List<Entry> migration = allowlist.entries().stream().filter(Entry::isMigration).toList();
            assertEquals(migration.size(), strictOnly.size(), strictOnly::toString);
            for (Entry entry : migration) {
                assertTrue(strictOnly.stream().anyMatch(p -> p.endsWith(entry.toString())), strictOnly::toString);
            }
        }

        /**
         * Task T143: the SWT_AWT bridge is deleted, and with it the last
         * migration seeds of the allowlist ({@code migration:T143}); no entry
         * is left for a class or a package of the bridge.
         */
        @Test
        void theAllowlistHasNoSeedOfTheBridgeSinceT143() throws IOException {
            Allowlist allowlist = Allowlist.load();
            assertEquals(List.of(), allowlist.errors());
            List<Entry> bridge = allowlist.entries().stream()
                    .filter(entry -> entry.kind().equals("migration:T143") || RcpBridgeFreeProductTest
                            .isBridgeClass(entry.origin().endsWith("*") ? entry.origin().replace("*", "") : entry.origin()))
                    .toList();
            assertEquals(List.of(), bridge);
        }

        @Test
        void boundaryEntriesOnlyFromCoreAwt() {
            Allowlist allowlist = Allowlist.parse(List.of(
                    "iped/rcp/views/gallery/GalleryThumbProvider -> javax/imageio/ImageIO ; decoding ; boundary",
                    "iped/rcp/core/awt/AwtImages -> javax/imageio/ImageIO ; headless decoding ; boundary",
                    "iped/rcp/core/awt/* -> * ; everything ; boundary"));
            List<String> errors = allowlist.errors();
            assertEquals(2, errors.size(), errors::toString);
            assertTrue(errors.get(0).contains("line 1") && errors.get(0).contains("iped/rcp/core/awt/"),
                    errors::toString);
            assertTrue(errors.get(1).contains("line 3"), errors::toString);
            assertEquals(1, allowlist.entries().size());
        }

        @Test
        void permittedEntriesNeverCoverToolkit() {
            Allowlist allowlist = Allowlist.parse(List.of(
                    "iped/rcp/core/** -> javax/imageio/ImageIO ; decoding ; permitted",
                    "iped/rcp/core/** -> java/awt/Color#getRGB()I ; color value ; permitted",
                    "iped/rcp/core/** -> * ; anything ; permitted",
                    "iped/rcp/core/** -> iped/viewers/api/* ; whole package ; permitted",
                    "iped/rcp/core/** -> iped/viewers/api/IFilter ; legacy filter API ; permitted"));
            assertEquals(4, allowlist.errors().size(), allowlist.errors()::toString);
            assertEquals(1, allowlist.entries().size());
            assertEquals("iped/viewers/api/IFilter", allowlist.entries().get(0).target());
        }

        @Test
        void nestedOriginsAndMembersOutsideMigrationAreRejected() {
            Allowlist allowlist = Allowlist.parse(List.of(
                    "iped/rcp/views/Foo$Bar -> java/awt/Color ; nested origin ; migration:T122",
                    "iped/rcp/core/** -> iped/utils/IOUtil#isToOpenExternally ; external open ; permitted",
                    "iped/rcp/core/awt/AwtImages -> iped/engine/data/IPEDSource#<init>(Ljava/io/File;)V ; case ;"
                            + " boundary",
                    "iped/rcp/views/Foo -> iped/utils/IOUtil#isToOpenExternally ; external open ; migration:T999"));
            List<String> errors = allowlist.errors();
            assertEquals(3, errors.size(), errors::toString);
            assertTrue(errors.get(0).startsWith("allowlist line 1:") && errors.get(0).contains("top-level"),
                    errors::toString);
            assertTrue(errors.get(1).startsWith("allowlist line 2:") && errors.get(1).contains("migration"),
                    errors::toString);
            assertTrue(errors.get(2).startsWith("allowlist line 3:") && errors.get(2).contains("migration"),
                    errors::toString);
            assertEquals(1, allowlist.entries().size());
            assertTrue(allowlist.entries().get(0).isMigration());
        }

        @Test
        void malformedEntriesAreRejected() {
            Allowlist allowlist = Allowlist.parse(List.of(
                    "# comment",
                    "",
                    "iped.rcp.views.Foo -> java/awt/Color ; dotted name ; migration:T122",
                    "iped/rcp/views/Foo java/awt/Color ; no arrow ; migration:T122",
                    "iped/rcp/views/Foo -> java/awt/Color ; reason ; temporary",
                    "iped/rcp/views/Foo -> java/awt/Color ;  ; migration:T122",
                    "iped/rcp/views/Foo -> java/awt/Color ; reason; with ; migration:T122",
                    "iped/rcp/views/Foo -> java/awt/Color ; reason ; migration:T122",
                    "iped/rcp/views/Foo -> java/awt/Color ; same entry again ; migration:T122"));
            List<String> errors = allowlist.errors();
            assertEquals(6, errors.size(), errors::toString);
            for (int line = 3; line <= 7; line++) {
                String prefix = "allowlist line " + line + ":";
                assertTrue(errors.stream().anyMatch(e -> e.startsWith(prefix)), errors::toString);
            }
            assertTrue(errors.get(5).startsWith("allowlist line 9: duplicates"), errors::toString);
            assertEquals(1, allowlist.entries().size());
        }
    }

    // ------------------------------------------------------------------------
    // Fixtures: compiled with the tests, read as bytes, never instantiated
    // ------------------------------------------------------------------------

    /** A Swing class reference. */
    static final class SwingFixture {
        Object panel() {
            return new javax.swing.JPanel();
        }
    }

    /** Toolkit types named only by a method descriptor and by a generic signature. */
    static final class DescriptorFixture {
        java.util.List<java.awt.Point> points;

        void paint(java.awt.Color color) {
            // the parameter type lives in the descriptor only
        }
    }

    /** JavaFX named only by a string, as the thread marshalling of the bridge did by reflection until T143. */
    static final class ReflectionFixture {
        Class<?> platform() throws ClassNotFoundException {
            return Class.forName("javafx.application.Platform");
        }
    }

    /** The case constructor that asks for a missing image by a Swing dialog, and the one the RCP uses. */
    static final class MemberFixture {
        Object open(File caseDir) {
            return new iped.engine.data.IPEDSource(caseDir);
        }

        Object openWithoutDialog(File caseDir) {
            return new iped.engine.data.IPEDSource(caseDir, null, false);
        }
    }

    /** The engine method that asks for a moved data source container by a Swing dialog (task T125). */
    static final class MovedContainerFixture {
        void ask(iped.utils.SeekableInputStreamFactory factory, File moduleDir) throws java.io.IOException {
            iped.engine.task.index.IndexItem.checkIfExistsAndAsk(factory, moduleDir);
        }
    }

    /** Long, double and dynamic (lambda) constants before the member references. */
    static final class ConstantsFixture {
        static final long BIG = 0x1234_5678_9ABC_DEF0L;
        static double RATIO = 0.123456789d;

        Runnable task() {
            return () -> java.util.Objects.requireNonNull(this);
        }

        double value(long input) {
            return input * BIG + RATIO * 31.5d;
        }
    }

    /** The iped-app art named by its path, and strings that only look like it (task T207). */
    static final class LegacyArtFixture {
        String windowIcon() {
            return "iped/app/icon/search16.png";
        }

        String toggle() {
            return "/iped/app/ui/time.png";
        }

        String toolbarIcon(String name) {
            return "/iped/app/ui/" + name + ".png";
        }

        String notAPath() {
            return "iped.app.ui.App of iped-app";
        }
    }

    /** The headless java.beans property change types, which the guard allows. */
    static final class BeansFixture {
        java.beans.PropertyChangeListener listener() {
            return event -> java.util.Objects.requireNonNull(event.getPropertyName());
        }
    }
}
