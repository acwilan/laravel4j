import com.sun.source.doctree.DocCommentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.DocTrees;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePathScanner;

import javax.lang.model.element.Modifier;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Checks source declarations, including types outside the published reference. */
class CheckJavadoc {
    public static void main(String[] args) throws Exception {
        var parser = DocumentBuilderFactory.newInstance();
        parser.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var modules = parser.newDocumentBuilder().parse("pom.xml").getElementsByTagName("module");
        List<Path> framework = new ArrayList<>();
        for (int i = 0; i < modules.getLength(); i++) {
            framework.addAll(sources(Path.of(modules.item(i).getTextContent().strip(), "src/main/java")));
        }
        var starter = sources(Path.of("cli/src/main/resources/starter/src/main/java"));
        if (framework.isEmpty() || starter.isEmpty()) {
            throw new IllegalStateException("Expected both framework and starter sources");
        }

        int missing = check(framework, true) + check(starter, false);
        if (missing > 0) {
            System.err.println("Missing Javadoc on " + missing + " declaration(s)");
            System.exit(1);
        }
    }

    private static List<Path> sources(Path root) throws Exception {
        try (var files = Files.walk(root)) {
            return files.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java"))
                    .sorted()
                    .toList();
        }
    }

    private static int check(List<Path> sources, boolean framework) throws Exception {
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (var files = compiler.getStandardFileManager(diagnostics, null, java.nio.charset.StandardCharsets.UTF_8)) {
            var task = (JavacTask) compiler.getTask(null, files, diagnostics, List.of("-proc:none"), null,
                    files.getJavaFileObjectsFromPaths(sources));
            var trees = DocTrees.instance(task);
            var units = task.parse();
            for (var diagnostic : diagnostics.getDiagnostics()) {
                if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                    throw new IllegalStateException(diagnostic.toString());
                }
            }
            int missing = 0;
            for (var unit : units) {
                var scanner = new Coverage(trees, unit);
                scanner.scan(unit, framework);
                missing += scanner.missing;
            }
            return missing;
        }
    }

    private static final class Coverage extends TreePathScanner<Void, Boolean> {
        private final DocTrees trees;
        private final CompilationUnitTree unit;
        private int missing;

        private Coverage(DocTrees trees, CompilationUnitTree unit) {
            this.trees = trees;
            this.unit = unit;
        }

        @Override
        public Void visitClass(ClassTree type, Boolean exportedScope) {
            var parent = getCurrentPath().getParentPath().getLeaf();
            boolean named = !type.getSimpleName().isEmpty();
            if (named) {
                requireComment(type, type.getSimpleName().toString());
            }
            boolean exported = exportedScope && named
                    && (parent instanceof CompilationUnitTree || parent instanceof ClassTree)
                    && visible(type.getModifiers().getFlags(), parent);
            return super.visitClass(type, exported);
        }

        @Override
        public Void visitMethod(MethodTree method, Boolean exportedScope) {
            var parent = getCurrentPath().getParentPath().getLeaf();
            if (exportedScope && visible(method.getModifiers().getFlags(), parent)) {
                requireComment(method, method.getName().toString());
            }
            return super.visitMethod(method, false);
        }

        @Override
        public Void visitVariable(VariableTree variable, Boolean exportedScope) {
            var flags = variable.getModifiers().getFlags();
            var parent = getCurrentPath().getParentPath().getLeaf();
            if (exportedScope && parent instanceof ClassTree && visible(flags, parent)) {
                requireComment(variable, variable.getName().toString());
            }
            return super.visitVariable(variable, false);
        }

        private static boolean visible(Set<Modifier> flags, Tree parent) {
            return flags.contains(Modifier.PUBLIC) || flags.contains(Modifier.PROTECTED)
                    || (!flags.contains(Modifier.PRIVATE)
                    && (parent.getKind() == Tree.Kind.INTERFACE || parent.getKind() == Tree.Kind.ANNOTATION_TYPE));
        }

        private void requireComment(Tree declaration, String name) {
            DocCommentTree comment = trees.getDocCommentTree(getCurrentPath());
            if (comment == null || comment.getFullBody().isEmpty()) {
                long position = trees.getSourcePositions().getStartPosition(unit, declaration);
                System.err.printf("%s:%d: missing Javadoc for %s%n", Path.of(unit.getSourceFile().toUri()),
                        unit.getLineMap().getLineNumber(position), name);
                missing++;
            }
        }
    }
}
