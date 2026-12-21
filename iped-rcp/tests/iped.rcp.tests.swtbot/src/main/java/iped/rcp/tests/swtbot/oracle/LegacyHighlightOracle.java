package iped.rcp.tests.swtbot.oracle;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.DOMException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import iped.viewers.HtmlViewer;
import iped.viewers.api.AbstractViewer;

/**
 * Task T145: the oracle of the highlight of the HTML family viewers, run in a
 * JVM of its own, never in the JVM of the workbench under test (started by
 * {@code iped.rcp.tests.swtbot.LegacyHighlightChild}, with the jars of the
 * wrapper bundle on its class path and this class copied out of the test
 * bundle).
 *
 * <p>
 * The legacy highlight ({@code HtmlViewer.highlightNode}, the legacy code
 * itself, unchanged since task T133) over a document: an instance of the legacy
 * viewer made without its constructor (which builds a {@code JFXPanel} and
 * starts JavaFX), with the fields the walk reads, and the document rebuilt as a
 * W3C DOM. The walk reaches the web engine only to open the {@code details} of
 * a hit ({@code isNavigableTree}) and to scroll to the first hit
 * ({@code shouldScrollToHit()}): both are kept off, and neither changes the
 * hits. Loading the legacy viewer loads the JavaFX classes of its fields; that
 * is why it runs here, out of the JVM the toolkit probe of T145 watches.
 *
 * <p>
 * Protocol, one line each way per document, UTF-8: the request
 * {@code {"terms":[...],"doc":<node>}} (a node is {@code {"t":type,"n":name,"v":value,"c":[nodes]}},
 * as the SWTBot classes serialize the document the web engine built), the
 * answer {@code {"count":n,"texts":[...]}} or {@code {"error":"..."}}. The JVM
 * ends when its input ends. No nested class: the client copies only this class
 * file.
 */
public final class LegacyHighlightOracle {

    private LegacyHighlightOracle() {
    }

    /** Answers the requests of the standard input until it ends. */
    public static void main(String[] args) throws Exception {
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        // the protocol channel, not a log
        Writer out = new OutputStreamWriter(new FileOutputStream(FileDescriptor.out), StandardCharsets.UTF_8);
        String line;
        while ((line = in.readLine()) != null) {
            if (line.isBlank()) {
                continue;
            }
            JsonObject answer;
            try {
                JsonObject request = JsonParser.parseString(line).getAsJsonObject();
                List<String> terms = new ArrayList<>();
                for (JsonElement term : request.getAsJsonArray("terms")) { //$NON-NLS-1$
                    terms.add(term.getAsString());
                }
                answer = highlight(request.getAsJsonObject("doc"), terms); //$NON-NLS-1$
            } catch (InvocationTargetException e) {
                answer = error("the legacy highlight failed: " + stack(e.getCause())); //$NON-NLS-1$
            } catch (Throwable t) {
                answer = error("the oracle failed: " + stack(t)); //$NON-NLS-1$
            }
            out.write(answer.toString());
            out.write('\n');
            out.flush();
        }
    }

    /**
     * The legacy hits of {@code root} for {@code terms}, given in the order
     * the client iterated them (the legacy {@code FileProcessor} keeps them in
     * a {@code HashSet}, built here in the same insertion order).
     */
    static JsonObject highlight(JsonObject root, List<String> terms) throws Exception {
        Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        document.appendChild(build(document, root));
        HtmlViewer viewer = allocate();
        Set<String> legacyTerms = new HashSet<>();
        legacyTerms.addAll(terms);
        Object exec = new Object();
        set(HtmlViewer.class, viewer, "doc", document); //$NON-NLS-1$
        set(HtmlViewer.class, viewer, "highlightTerms", legacyTerms); //$NON-NLS-1$
        set(HtmlViewer.class, viewer, "hits", new ArrayList<Object>()); //$NON-NLS-1$
        set(HtmlViewer.class, viewer, "currExec", exec); //$NON-NLS-1$
        set(HtmlViewer.class, viewer, "isNavigableTree", false); //$NON-NLS-1$
        set(HtmlViewer.class, viewer, "scrollToPositionDone", true); //$NON-NLS-1$
        set(AbstractViewer.class, viewer, "totalHits", 0); //$NON-NLS-1$
        set(AbstractViewer.class, viewer, "currentHit", -1); //$NON-NLS-1$
        Method walk = HtmlViewer.class.getDeclaredMethod("highlightNode", Node.class, boolean.class, Object.class); //$NON-NLS-1$
        walk.setAccessible(true);
        walk.invoke(viewer, document, false, exec);
        int total = (Integer) get(AbstractViewer.class, viewer, "totalHits"); //$NON-NLS-1$
        JsonArray texts = new JsonArray();
        for (Object hit : (List<?>) get(HtmlViewer.class, viewer, "hits")) { //$NON-NLS-1$
            texts.add(((Element) hit).getTextContent());
        }
        JsonObject answer = new JsonObject();
        answer.addProperty("count", total); //$NON-NLS-1$
        answer.add("texts", texts); //$NON-NLS-1$
        return answer;
    }

    private static Node build(Document document, JsonObject node) {
        int type = node.get("t").getAsInt(); //$NON-NLS-1$
        if (type == Node.TEXT_NODE) {
            return document.createTextNode(node.get("v").getAsString()); //$NON-NLS-1$
        }
        if (type != Node.ELEMENT_NODE) {
            // a comment, a processing instruction...: the legacy walk only
            // goes through it, it holds no text node
            return document.createComment(""); //$NON-NLS-1$
        }
        Element element;
        try {
            element = document.createElement(node.get("n").getAsString()); //$NON-NLS-1$
        } catch (DOMException e) {
            // a name HTML accepts and XML does not: only body, script and style matter to the walk
            element = document.createElement("x-invalid-name"); //$NON-NLS-1$
        }
        JsonArray children = node.getAsJsonArray("c"); //$NON-NLS-1$
        for (JsonElement child : children) {
            element.appendChild(build(document, child.getAsJsonObject()));
        }
        return element;
    }

    private static HtmlViewer allocate() throws ReflectiveOperationException {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe", true, ClassLoader.getPlatformClassLoader()); //$NON-NLS-1$
        Field field = unsafeClass.getDeclaredField("theUnsafe"); //$NON-NLS-1$
        field.setAccessible(true);
        Object unsafe = field.get(null);
        return (HtmlViewer) unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, HtmlViewer.class); //$NON-NLS-1$
    }

    private static void set(Class<?> owner, Object target, String name, Object value)
            throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object get(Class<?> owner, Object target, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static JsonObject error(String message) {
        JsonObject answer = new JsonObject();
        answer.addProperty("error", message); //$NON-NLS-1$
        return answer;
    }

    private static String stack(Throwable t) {
        StringWriter text = new StringWriter();
        t.printStackTrace(new PrintWriter(text));
        return text.toString();
    }
}
