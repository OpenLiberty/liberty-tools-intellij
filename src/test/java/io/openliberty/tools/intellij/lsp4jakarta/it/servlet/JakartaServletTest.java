/*******************************************************************************
 * Copyright (c) 2021, 2026 IBM Corporation and others.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *     IBM Corporation - initial API and implementation
 *******************************************************************************/

package io.openliberty.tools.intellij.lsp4jakarta.it.servlet;

import com.google.gson.JsonPrimitive;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import io.openliberty.tools.intellij.lsp4jakarta.it.core.BaseJakartaTest;
import io.openliberty.tools.intellij.lsp4jakarta.it.core.JakartaForJavaAssert;
import io.openliberty.tools.intellij.lsp4mp4ij.psi.core.utils.IPsiUtils;
import io.openliberty.tools.intellij.lsp4mp4ij.psi.internal.core.ls.PsiUtilsLSImpl;
import org.eclipse.lsp4j.CodeAction;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4jakarta.commons.JakartaJavaDiagnosticsParams;
import org.eclipse.lsp4jakarta.commons.JakartaJavaCodeActionParams;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.io.File;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;

@RunWith(JUnit4.class)
public class JakartaServletTest extends BaseJakartaTest {

    @Test
    public void ExtendWebServlet() throws Exception {
        Module module = createMavenModule(new File("src/test/resources/projects/maven/jakarta-sample"));
        IPsiUtils utils = PsiUtilsLSImpl.getInstance(getProject());

        VirtualFile javaFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(ModuleUtilCore.getModuleDirPath(module)
                + "/src/main/java/io/openliberty/sample/jakarta/servlet/DontExtendHttpServlet.java");
        String uri = VfsUtilCore.virtualToIoFile(javaFile).toURI().toString();

        JakartaJavaDiagnosticsParams diagnosticsParams = new JakartaJavaDiagnosticsParams();
        diagnosticsParams.setUris(Arrays.asList(uri));

        // expected
        Diagnostic d = JakartaForJavaAssert.d(5, 13, 34, "Annotated classes with @WebServlet must extend the HttpServlet class.",
                DiagnosticSeverity.Error, "jakarta-servlet", "ExtendHttpServlet");

        JakartaForJavaAssert.assertJavaDiagnostics(diagnosticsParams, utils, d);

        // test associated quick-fix code action
        JakartaJavaCodeActionParams codeActionParams = JakartaForJavaAssert.createCodeActionParams(uri, d);
        String newText = "package io.openliberty.sample.jakarta.servlet;\n\n" +
                "import jakarta.servlet.annotation.WebServlet;\nimport jakarta.servlet.http.HttpServlet;\n\n" +
                "@WebServlet(name = \"demoServlet\", urlPatterns = {\"/demo\"})\n" +
                "public class DontExtendHttpServlet extends HttpServlet {\n\n}";

        TextEdit te = JakartaForJavaAssert.te(0, 0, 7, 1, newText);
        CodeAction ca = JakartaForJavaAssert.ca(uri, "Let 'DontExtendHttpServlet' extend 'HttpServlet'", d, te);
        JakartaForJavaAssert.assertJavaCodeAction(codeActionParams, utils, ca);
    }

    @Test
    public void CompleteWebServletAnnotation() throws Exception {
        Module module = createMavenModule(new File("src/test/resources/projects/maven/jakarta-sample"));
        IPsiUtils utils = PsiUtilsLSImpl.getInstance(getProject());

        VirtualFile javaFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(ModuleUtilCore.getModuleDirPath(module)
                + "/src/main/java/io/openliberty/sample/jakarta/servlet/InvalidWebServlet.java");
        String uri = VfsUtilCore.virtualToIoFile(javaFile).toURI().toString();

        JakartaJavaDiagnosticsParams diagnosticsParams = new JakartaJavaDiagnosticsParams();
        diagnosticsParams.setUris(Arrays.asList(uri));

        Diagnostic d = JakartaForJavaAssert.d(9, 0, 13,
                "The @WebServlet annotation must define the attribute 'urlPatterns' or 'value'.",
                DiagnosticSeverity.Error, "jakarta-servlet", "CompleteHttpServletAttributes");

        JakartaForJavaAssert.assertJavaDiagnostics(diagnosticsParams, utils, d);

        JakartaJavaCodeActionParams codeActionParams = JakartaForJavaAssert.createCodeActionParams(uri, d);
        String newText = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet.ServletException;\n" +
                "import jakarta.servlet.annotation.WebServlet;\nimport jakarta.servlet.http.HttpServlet;\n" +
                "import jakarta.servlet.http.HttpServletRequest;\nimport jakarta.servlet.http.HttpServletResponse;\n" +
                "import java.io.IOException;\n\n@WebServlet(urlPatterns={})\npublic class InvalidWebServlet extends HttpServlet {\n\t" +
                "@Override\n\tprotected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, " +
                "IOException {\n\t\tres.setContentType(\"text/html;charset=UTF-8\");\n\t\tres.getWriter().println(\"Hello Jakarta EE 9 + " +
                "Open Liberty!\");\n\t}\n}";
        TextEdit te1 = JakartaForJavaAssert.te(0, 0, 16, 1, newText);
        CodeAction ca1 = JakartaForJavaAssert.ca(uri, "Add the `urlPatterns` attribute to @WebServlet", d, te1);

        String newText1 = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet.ServletException;\n" +
                "import jakarta.servlet.annotation.WebServlet;\nimport jakarta.servlet.http.HttpServlet;\n" +
                "import jakarta.servlet.http.HttpServletRequest;\nimport jakarta.servlet.http.HttpServletResponse;\n" +
                "import java.io.IOException;\n\n@WebServlet({})\npublic class InvalidWebServlet extends HttpServlet {\n\t" +
                "@Override\n\tprotected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {\n\t\t" +
                "res.setContentType(\"text/html;charset=UTF-8\");\n\t\tres.getWriter().println(\"Hello Jakarta EE 9 + Open Liberty!\");\n\t}\n}";
        TextEdit te2 = JakartaForJavaAssert.te(0, 0, 16, 1, newText1);
        CodeAction ca2 = JakartaForJavaAssert.ca(uri, "Add the `value` attribute to @WebServlet", d, te2);
        JakartaForJavaAssert.assertJavaCodeAction(codeActionParams, utils, ca1, ca2);
    }

    @Test
    public void RemoveDuplicateAttribute() throws Exception {
        Module module = createMavenModule(new File("src/test/resources/projects/maven/jakarta-sample"));
        IPsiUtils utils = PsiUtilsLSImpl.getInstance(getProject());

        VirtualFile javaFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(ModuleUtilCore.getModuleDirPath(module)
                + "/src/main/java/io/openliberty/sample/jakarta/servlet/DuplicateAttributeWebServlet.java");
        String uri = VfsUtilCore.virtualToIoFile(javaFile).toURI().toString();

        JakartaJavaDiagnosticsParams diagnosticsParams = new JakartaJavaDiagnosticsParams();
        diagnosticsParams.setUris(Arrays.asList(uri));

        Diagnostic d = JakartaForJavaAssert.d(5, 0, 41,
                "The @WebServlet annotation cannot have both 'value' and 'urlPatterns' attributes specified at once.",
                DiagnosticSeverity.Error, "jakarta-servlet", "InvalidHttpServletAttribute");

        JakartaForJavaAssert.assertJavaDiagnostics(diagnosticsParams, utils, d);
        String newText = "package io.openliberty.sample.jakarta.servlet;\n\n" +
                "import jakarta.servlet.annotation.WebServlet;\nimport jakarta.servlet.http.HttpServlet;\n\n@WebServlet( value = \"\")\n" +
                "public class DuplicateAttributeWebServlet extends HttpServlet {\n\n}\n\n";
        String newText1 = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet.annotation.WebServlet;\n" +
                "import jakarta.servlet.http.HttpServlet;\n\n@WebServlet(urlPatterns = \"\" )\n" +
                "public class DuplicateAttributeWebServlet extends HttpServlet {\n\n}\n\n";

        JakartaJavaCodeActionParams codeActionParams = JakartaForJavaAssert.createCodeActionParams(uri, d);
        TextEdit te1 = JakartaForJavaAssert.te(0, 0, 10, 0, newText);
        CodeAction ca1 = JakartaForJavaAssert.ca(uri, "Remove the `urlPatterns` attribute from @WebServlet", d, te1);

        TextEdit te2 = JakartaForJavaAssert.te(0, 0, 10, 0, newText1);
        CodeAction ca2 = JakartaForJavaAssert.ca(uri, "Remove the `value` attribute from @WebServlet", d, te2);
        JakartaForJavaAssert.assertJavaCodeAction(codeActionParams, utils, ca1, ca2);
    }

    @Test
    public void CompleteWebFilterAnnotation() throws Exception {
        Module module = createMavenModule(new File("src/test/resources/projects/maven/jakarta-sample"));
        IPsiUtils utils = PsiUtilsLSImpl.getInstance(getProject());

        VirtualFile javaFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(ModuleUtilCore.getModuleDirPath(module)
                + "/src/main/java/io/openliberty/sample/jakarta/servlet/InvalidWebFilter.java");
        String uri = VfsUtilCore.virtualToIoFile(javaFile).toURI().toString();

        JakartaJavaDiagnosticsParams diagnosticsParams = new JakartaJavaDiagnosticsParams();
        diagnosticsParams.setUris(Arrays.asList(uri));

        Diagnostic d = JakartaForJavaAssert.d(5, 0, 12,
                "The annotation @WebFilter must define the attribute 'urlPatterns', 'servletNames' or 'value'.",
                DiagnosticSeverity.Error, "jakarta-servlet", "CompleteWebFilterAttributes");

        JakartaForJavaAssert.assertJavaDiagnostics(diagnosticsParams, utils, d);
        String newText = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet.Filter;\n" +
                "import jakarta.servlet.annotation.WebFilter;\n\n@WebFilter(servletNames={})\npublic abstract class InvalidWebFilter " +
                "implements Filter {\n\n}\n\n\n";
        String newText1 = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet.Filter;\n" +
                "import jakarta.servlet.annotation.WebFilter;\n\n@WebFilter(urlPatterns={})\npublic abstract class InvalidWebFilter " +
                "implements Filter {\n\n}\n\n\n";
        String newText2 = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet.Filter;\n" +
                "import jakarta.servlet.annotation.WebFilter;\n\n@WebFilter({})\npublic abstract class InvalidWebFilter " +
                "implements Filter {\n\n}\n\n\n";

        JakartaJavaCodeActionParams codeActionParams = JakartaForJavaAssert.createCodeActionParams(uri, d);
        TextEdit te1 = JakartaForJavaAssert.te(0, 0, 11, 0, newText);
        CodeAction ca1 = JakartaForJavaAssert.ca(uri, "Add the `servletNames` attribute to @WebFilter", d, te1);

        TextEdit te2 = JakartaForJavaAssert.te(0, 0, 11, 0, newText1);
        CodeAction ca2 = JakartaForJavaAssert.ca(uri, "Add the `urlPatterns` attribute to @WebFilter", d, te2);

        TextEdit te3 = JakartaForJavaAssert.te(0, 0, 11, 0, newText2);
        CodeAction ca3 = JakartaForJavaAssert.ca(uri, "Add the `value` attribute to @WebFilter", d, te3);
        JakartaForJavaAssert.assertJavaCodeAction(codeActionParams, utils, ca1, ca2, ca3);

    }

    @Test
    public void RemoveDuplicateWebFilterAttributes() throws Exception {
        Module module = createMavenModule(new File("src/test/resources/projects/maven/jakarta-sample"));
        IPsiUtils utils = PsiUtilsLSImpl.getInstance(getProject());

        VirtualFile javaFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(ModuleUtilCore.getModuleDirPath(module)
                + "/src/main/java/io/openliberty/sample/jakarta/servlet/DuplicateAttributeWebFilter.java");
        String uri = VfsUtilCore.virtualToIoFile(javaFile).toURI().toString();

        JakartaJavaDiagnosticsParams diagnosticsParams = new JakartaJavaDiagnosticsParams();
        diagnosticsParams.setUris(Arrays.asList(uri));

        Diagnostic d = JakartaForJavaAssert.d(5, 0, 40,
                "The annotation @WebFilter can not have both 'value' and 'urlPatterns' attributes specified at once.",
                DiagnosticSeverity.Error, "jakarta-servlet", "InvalidWebFilterAttribute");

        JakartaForJavaAssert.assertJavaDiagnostics(diagnosticsParams, utils, d);
        String newText1 = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet.annotation.WebFilter;\n" +
                "import jakarta.servlet.Filter;\n\n@WebFilter( value = \"\")\n" +
                "public abstract class DuplicateAttributeWebFilter implements Filter {\n\n}\n\n";
        String newText2 = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet.annotation.WebFilter;\n" +
                "import jakarta.servlet.Filter;\n\n@WebFilter(urlPatterns = \"\" )\n" +
                "public abstract class DuplicateAttributeWebFilter implements Filter {\n\n}\n\n";

        JakartaJavaCodeActionParams codeActionParams = JakartaForJavaAssert.createCodeActionParams(uri, d);

        TextEdit te1 = JakartaForJavaAssert.te(0, 0, 10, 0, newText1);
        CodeAction ca1 = JakartaForJavaAssert.ca(uri, "Remove the `urlPatterns` attribute from @WebFilter", d, te1);

        TextEdit te2 = JakartaForJavaAssert.te(0, 0, 10, 0, newText2);
        CodeAction ca2 = JakartaForJavaAssert.ca(uri, "Remove the `value` attribute from @WebFilter", d, te2);
        JakartaForJavaAssert.assertJavaCodeAction(codeActionParams, utils, ca1, ca2);
    }

    @Test
    public void implementFilter() throws Exception {
        Module module = createMavenModule(new File("src/test/resources/projects/maven/jakarta-sample"));
        IPsiUtils utils = PsiUtilsLSImpl.getInstance(getProject());

        VirtualFile javaFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(ModuleUtilCore.getModuleDirPath(module)
                + "/src/main/java/io/openliberty/sample/jakarta/servlet/DontImplementFilter.java");
        String uri = VfsUtilCore.virtualToIoFile(javaFile).toURI().toString();

        JakartaJavaDiagnosticsParams diagnosticsParams = new JakartaJavaDiagnosticsParams();
        diagnosticsParams.setUris(Arrays.asList(uri));

        Diagnostic d = JakartaForJavaAssert.d(5, 13, 32, "Annotated classes with @WebFilter must implement the Filter interface.",
                DiagnosticSeverity.Error, "jakarta-servlet", "ImplementFilter");

        JakartaForJavaAssert.assertJavaDiagnostics(diagnosticsParams, utils, d);

        // test associated quick-fix code action
        JakartaJavaCodeActionParams codeActionParams = JakartaForJavaAssert.createCodeActionParams(uri, d);
        String newText = "package io.openliberty.sample.jakarta.servlet;" +
                "\n\nimport jakarta.servlet.Filter;\nimport jakarta.servlet.annotation.WebFilter;" +
                "\n\n@WebFilter(urlPatterns = {\"/filter\"})\npublic class DontImplementFilter implements " +
                "Filter {\n\n}";
        TextEdit te = JakartaForJavaAssert.te(0, 0, 7, 1, newText);

        CodeAction ca = JakartaForJavaAssert.ca(uri, "Let 'DontImplementFilter' implement 'Filter'", d, te);
            JakartaForJavaAssert.assertJavaCodeAction(codeActionParams, utils, ca);
    }

    @Test
    public void implementListener() throws Exception {
        Module module = createMavenModule(new File("src/test/resources/projects/maven/jakarta-sample"));
        IPsiUtils utils = PsiUtilsLSImpl.getInstance(getProject());

        VirtualFile javaFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(ModuleUtilCore.getModuleDirPath(module)
                + "/src/main/java/io/openliberty/sample/jakarta/servlet/DontImplementListener.java");
        String uri = VfsUtilCore.virtualToIoFile(javaFile).toURI().toString();

        JakartaJavaDiagnosticsParams diagnosticsParams = new JakartaJavaDiagnosticsParams();
        diagnosticsParams.setUris(Arrays.asList(uri));

        Diagnostic d = JakartaForJavaAssert.d(5, 13, 34, "Annotated classes with @WebListener must implement one or more of the following interfaces: ServletContextListener, ServletContextAttributeListener, ServletRequestListener, ServletRequestAttributeListener, HttpSessionListener, HttpSessionAttributeListener, or HttpSessionIdListener.",
                DiagnosticSeverity.Error, "jakarta-servlet", "ImplementListener");

        JakartaForJavaAssert.assertJavaDiagnostics(diagnosticsParams, utils, d);

        // test associated quick-fix code action
        JakartaJavaCodeActionParams codeActionParams = JakartaForJavaAssert.createCodeActionParams(uri, d);

        String newText = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet.annotation." +
                "WebListener;\nimport jakarta.servlet.http.HttpSessionAttributeListener;\n\n@WebListener\n" +
                "public class DontImplementListener implements HttpSessionAttributeListener {\n\n}";
        TextEdit te1 = JakartaForJavaAssert.te(0, 0, 7, 1, newText);
        CodeAction ca1 = JakartaForJavaAssert.ca(uri, "Let 'DontImplementListener' implement 'HttpSessionAttributeListener'", d, te1);

        newText = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet.annotation." +
                "WebListener;\nimport jakarta.servlet.http.HttpSessionIdListener;\n\n@WebListener\n" +
                "public class DontImplementListener implements HttpSessionIdListener {\n\n}";
        TextEdit te2 = JakartaForJavaAssert.te(0, 0, 7, 1, newText);
        CodeAction ca2 = JakartaForJavaAssert.ca(uri, "Let 'DontImplementListener' implement 'HttpSessionIdListener'", d, te2);

        newText = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet.annotation." +
                "WebListener;\nimport jakarta.servlet.http.HttpSessionListener;\n\n@WebListener\npublic" +
                " class DontImplementListener implements HttpSessionListener {\n\n}";
        TextEdit te3 = JakartaForJavaAssert.te(0, 0, 7, 1, newText);
        CodeAction ca3 = JakartaForJavaAssert.ca(uri, "Let 'DontImplementListener' implement 'HttpSessionListener'", d, te3);

        newText = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet." +
                "ServletContextAttributeListener;\nimport jakarta.servlet.annotation.WebListener;\n\n" +
                "@WebListener\npublic class DontImplementListener implements ServletContextAttributeListener {\n\n}";
        TextEdit te4 = JakartaForJavaAssert.te(0, 0, 7, 1, newText);
        CodeAction ca4 = JakartaForJavaAssert.ca(uri, "Let 'DontImplementListener' implement 'ServletContextAttributeListener'", d, te4);

        newText = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet.ServletContextListener;" +
                "\nimport jakarta.servlet.annotation.WebListener;\n\n@WebListener\npublic class DontImplementListener" +
                " implements ServletContextListener {\n\n}";
        TextEdit te5 = JakartaForJavaAssert.te(0, 0, 7, 1, newText);
        CodeAction ca5 = JakartaForJavaAssert.ca(uri, "Let 'DontImplementListener' implement 'ServletContextListener'", d, te5);

        newText = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet." +
                "ServletRequestAttributeListener;\nimport jakarta.servlet.annotation.WebListener;\n\n" +
                "@WebListener\npublic class DontImplementListener implements ServletRequestAttributeListener {\n\n}";
        TextEdit te6 = JakartaForJavaAssert.te(0, 0, 7, 1, newText);
        CodeAction ca6 = JakartaForJavaAssert.ca(uri, "Let 'DontImplementListener' implement 'ServletRequestAttributeListener'", d, te6);

        newText = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.servlet.ServletRequestListener;" +
                "\nimport jakarta.servlet.annotation.WebListener;\n\n@WebListener\npublic class DontImplementListener" +
                " implements ServletRequestListener {\n\n}";
        TextEdit te7 = JakartaForJavaAssert.te(0, 0, 7, 1, newText);
        CodeAction ca7 = JakartaForJavaAssert.ca(uri, "Let 'DontImplementListener' implement 'ServletRequestListener'", d, te7);

        JakartaForJavaAssert.assertJavaCodeAction(codeActionParams, utils, ca1, ca2, ca3, ca4, ca5, ca6, ca7);
    }
    @Test
    public void ExtendWebServletForDeclareRoles() throws Exception {
        Module module = createMavenModule(new File("src/test/resources/projects/maven/jakarta-sample"));
        IPsiUtils utils = PsiUtilsLSImpl.getInstance(getProject());

        VirtualFile javaFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(ModuleUtilCore.getModuleDirPath(module)
                + "/src/main/java/io/openliberty/sample/jakarta/servlet/DeclareRolesWithoutServlet.java");
        String uri = VfsUtilCore.virtualToIoFile(javaFile).toURI().toString();

        JakartaJavaDiagnosticsParams diagnosticsParams = new JakartaJavaDiagnosticsParams();
        diagnosticsParams.setUris(Arrays.asList(uri));

        // expected
        Diagnostic d = JakartaForJavaAssert.d(6, 13, 39, "Annotated classes with @DeclareRoles must implement the Servlet interface or its subclasses.",
                DiagnosticSeverity.Error, "jakarta-servlet", "ExtendHttpServlet");

        JakartaForJavaAssert.assertJavaDiagnostics(diagnosticsParams, utils, d);

        // test associated quick-fix code action
        JakartaJavaCodeActionParams codeActionParams = JakartaForJavaAssert.createCodeActionParams(uri, d);
        String newText = "package io.openliberty.sample.jakarta.servlet;\n\nimport jakarta.annotation.security.DeclareRoles;\n" +
                "import jakarta.servlet.http.HttpServlet;\n\n@DeclareRoles(\"Administrator\")\n" +
                "public class DeclareRolesWithoutServlet extends HttpServlet {\n\n}\n";

        TextEdit te = JakartaForJavaAssert.te(0, 0, 9, 0, newText);
        CodeAction ca = JakartaForJavaAssert.ca(uri, "Let 'DeclareRolesWithoutServlet' extend 'HttpServlet'", d, te);
        JakartaForJavaAssert.assertJavaCodeAction(codeActionParams, utils, ca);
    }

    // ------------------- URI path canonicalization (Servlet 6.0 sections 3.5.2, 3.5.3 and 12.2)

    private static final String CANON_DIR = "/src/main/java/io/openliberty/sample/jakarta/servlet/canonicalization/";
    private static final String MISSING_SLASH_MSG = "URL pattern '%s' must start with a '/' (unless an extension mapping starting with '*.').";
    private static final String ADD_SLASH = "Add leading '/' to URL pattern";
    private static final String GLOB_MSG = "URL pattern '%s' uses '/**', which in Jakarta Servlet is treated as an exact literal path match and does not match sub-paths.";

    private String canonUri(String className) throws Exception {
        Module module = createMavenModule(new File("src/test/resources/projects/maven/jakarta-sample"));
        VirtualFile javaFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(
                ModuleUtilCore.getModuleDirPath(module) + CANON_DIR + className + ".java");
        return VfsUtilCore.virtualToIoFile(javaFile).toURI().toString();
    }

    private static Diagnostic err(int endCharacter, String message, String code, String pattern) {
        return JakartaForJavaAssert.d(5, 0, endCharacter, message, DiagnosticSeverity.Error, "jakarta-servlet", code,
                pattern);
    }

    private static Diagnostic warn(int endCharacter, String message, String code, String pattern) {
        return JakartaForJavaAssert.d(5, 0, endCharacter, message, DiagnosticSeverity.Warning, "jakarta-servlet", code,
                pattern);
    }

    private void assertCanonDiagnostics(String uri, Diagnostic... expected) throws Exception {
        JakartaJavaDiagnosticsParams diagnosticsParams = new JakartaJavaDiagnosticsParams();
        diagnosticsParams.setUris(Arrays.asList(uri));
        JakartaForJavaAssert.assertJavaDiagnostics(diagnosticsParams, PsiUtilsLSImpl.getInstance(getProject()), expected);
    }

    private void assertCanonCodeActions(String uri, Diagnostic d, CodeAction... expected) {
        JakartaForJavaAssert.assertJavaCodeAction(JakartaForJavaAssert.createCodeActionParams(uri, d),
                PsiUtilsLSImpl.getInstance(getProject()), expected);
    }

    /**
     * Builds the expected code action. Quick fixes return the whole document, so the expected text is the
     * fixture with {@code oldText} replaced by {@code newText}.
     */
    private CodeAction fix(String uri, String title, Diagnostic d, String oldText, String newText) throws Exception {
        String original = new String(Files.readAllBytes(Paths.get(URI.create(uri))), StandardCharsets.UTF_8);
        assertTrue("Fixture must contain " + oldText, original.contains(oldText));
        String fixed = original.replace(oldText, newText);
        String[] lines = original.split("\n", -1);
        TextEdit te = JakartaForJavaAssert.te(0, 0, lines.length - 1, lines[lines.length - 1].length(), fixed);
        return JakartaForJavaAssert.ca(uri, title, d, te);
    }

    @Test
    public void missingLeadingSlashServlet() throws Exception {
        String uri = canonUri("MissingLeadingSlashServlet");
        Diagnostic d = err(40, String.format(MISSING_SLASH_MSG, "foo/bar"), "ServletUriMissingLeadingSlash", "foo/bar");
        assertCanonDiagnostics(uri, d);
        assertCanonCodeActions(uri, d, fix(uri, ADD_SLASH, d, "\"foo/bar\"", "\"/foo/bar\""));
    }

    @Test
    public void singleValueServlet() throws Exception {
        String uri = canonUri("SingleValueServlet");
        Diagnostic d = err(18, String.format(MISSING_SLASH_MSG, "foo"), "ServletUriMissingLeadingSlash", "foo");
        assertCanonDiagnostics(uri, d);
        assertCanonCodeActions(uri, d, fix(uri, ADD_SLASH, d, "\"foo\"", "\"/foo\""));
    }

    @Test
    public void valueAttributeFilter() throws Exception {
        String uri = canonUri("ValueAttributeFilter");
        Diagnostic d = err(25, String.format(MISSING_SLASH_MSG, "bar"), "ServletUriMissingLeadingSlash", "bar");
        assertCanonDiagnostics(uri, d);
        assertCanonCodeActions(uri, d, fix(uri, ADD_SLASH, d, "\"bar\"", "\"/bar\""));
    }

    @Test
    public void quoteInPatternServlet() throws Exception {
        String uri = canonUri("QuoteInPatternServlet");
        Diagnostic d = err(40, String.format(MISSING_SLASH_MSG, "foo'bar"), "ServletUriMissingLeadingSlash", "foo'bar");
        assertCanonDiagnostics(uri, d);
        assertCanonCodeActions(uri, d, fix(uri, ADD_SLASH, d, "\"foo'bar\"", "\"/foo'bar\""));
    }

    @Test
    public void validExtensionAndRootServlet() throws Exception {
        assertCanonDiagnostics(canonUri("ValidExtensionAndRootServlet"));
    }

    @Test
    public void fragmentAndQueryServlet() throws Exception {
        String uri = canonUri("FragmentAndQueryServlet");
        Diagnostic d1 = err(62, "URL pattern '/foo#fragment' must not contain a fragment identifier ('#').",
                "ServletUriContainsFragment", "/foo#fragment");
        Diagnostic d2 = err(62, "URL pattern '/bar?query=1' must not contain a query string ('?').",
                "ServletUriContainsQueryString", "/bar?query=1");
        assertCanonDiagnostics(uri, d1, d2);
        assertCanonCodeActions(uri, d1, fix(uri, "Remove fragment from URL pattern", d1, "\"/foo#fragment\"", "\"/foo\""));
        assertCanonCodeActions(uri, d2, fix(uri, "Remove query string from URL pattern", d2, "\"/bar?query=1\"", "\"/bar\""));
    }

    @Test
    public void wildcardAndGlobFilter() throws Exception {
        String uri = canonUri("WildcardAndGlobFilter");
        Diagnostic d1 = warn(60, String.format(GLOB_MSG, "/**"), "ServletUriSpringGlobPattern", "/**");
        Diagnostic d2 = err(60, "URL pattern '/foo/*/bar' contains an invalid wildcard placement. Wildcards are only permitted as '/*' suffix or '*.' prefix.",
                "ServletUriMisplacedWildcard", "/foo/*/bar");
        Diagnostic d3 = warn(60, String.format(GLOB_MSG, "/api/**"), "ServletUriSpringGlobPattern", "/api/**");
        assertCanonDiagnostics(uri, d1, d2, d3);
        // Each fix rewrites only the literal named by its own diagnostic
        assertCanonCodeActions(uri, d1, fix(uri, "Replace '/**' with '/*'", d1, "\"/**\"", "\"/*\""));
        assertCanonCodeActions(uri, d3, fix(uri, "Replace '/**' with '/*'", d3, "\"/api/**\"", "\"/api/*\""));
    }

    @Test
    public void quickFixWithJsonPrimitiveData() throws Exception {
        String uri = canonUri("WildcardAndGlobFilter");
        // Diagnostic data is a JsonPrimitive once it has been through a JSON round trip
        Diagnostic d = JakartaForJavaAssert.d(5, 0, 60, String.format(GLOB_MSG, "/api/**"), DiagnosticSeverity.Warning,
                "jakarta-servlet", "ServletUriSpringGlobPattern", new JsonPrimitive("/api/**"));
        assertCanonCodeActions(uri, d, fix(uri, "Replace '/**' with '/*'", d, "\"/api/**\"", "\"/api/*\""));
    }

    @Test
    public void globInMiddleServlet() throws Exception {
        String uri = canonUri("GlobInMiddleServlet");
        Diagnostic d = warn(34, String.format(GLOB_MSG, "/**/x"), "ServletUriSpringGlobPattern", "/**/x");
        assertCanonDiagnostics(uri, d);
        // Only a trailing '/**' can be replaced, so the fix would change nothing
        assertCanonCodeActions(uri, d);
    }

    @Test
    public void emptyAfterFixServlet() throws Exception {
        String uri = canonUri("EmptyAfterFixServlet");
        Diagnostic noSlashFragment = err(41, String.format(MISSING_SLASH_MSG, "#x"), "ServletUriMissingLeadingSlash", "#x");
        Diagnostic fragment = err(41, "URL pattern '#x' must not contain a fragment identifier ('#').", "ServletUriContainsFragment", "#x");
        Diagnostic noSlashQuery = err(41, String.format(MISSING_SLASH_MSG, "?y"), "ServletUriMissingLeadingSlash", "?y");
        Diagnostic query = err(41, "URL pattern '?y' must not contain a query string ('?').", "ServletUriContainsQueryString", "?y");
        assertCanonDiagnostics(uri, noSlashFragment, fragment, noSlashQuery, query);
        // Stripping would leave an empty string, which silently becomes a context-root mapping
        assertCanonCodeActions(uri, fragment);
        assertCanonCodeActions(uri, query);
    }

    @Test
    public void constantReferenceServlet() throws Exception {
        String uri = canonUri("ConstantReferenceServlet");
        // Constants are validated by their resolved value: "/api" and "/api" + "/v1" are valid, "api" is not
        Diagnostic d = err(150, String.format(MISSING_SLASH_MSG, "api"), "ServletUriMissingLeadingSlash", "api");
        assertCanonDiagnostics(uri, d);
        // The offending value lives in a constant, not in a string literal, so there is nothing to rewrite
        assertCanonCodeActions(uri, d);
    }

    @Test
    public void mixedLiteralAndConstantServlet() throws Exception {
        String uri = canonUri("MixedLiteralAndConstantServlet");
        Diagnostic literal = err(89, String.format(MISSING_SLASH_MSG, "lit"), "ServletUriMissingLeadingSlash", "lit");
        Diagnostic constant = err(89, String.format(MISSING_SLASH_MSG, "const"), "ServletUriMissingLeadingSlash", "const");
        // "/a" is valid; the literal "lit" and the constant "const" are both reported
        assertCanonDiagnostics(uri, literal, constant);
        // The fix on the literal edits only that literal, even though an invalid constant sits in the same annotation
        assertCanonCodeActions(uri, literal, fix(uri, ADD_SLASH, literal, "\"lit\"", "\"/lit\""));
        // The constant has no literal to rewrite
        assertCanonCodeActions(uri, constant);
    }

    @Test
    public void encodedAndBackslashServlet() throws Exception {
        String uri = canonUri("EncodedAndBackslashServlet");
        assertCanonDiagnostics(uri,
                err(70, "URL pattern '/foo%2Fbar' must not contain an encoded slash ('%2F').", "ServletUriEncodedSlash", "/foo%2Fbar"),
                err(70, "URL pattern '/foo\\bar' must not contain a backslash character ('\\').", "ServletUriContainsBackslash", "/foo\\bar"),
                err(70, "URL pattern '/foo%5Cbar' must not contain a backslash character ('\\').", "ServletUriContainsBackslash", "/foo%5Cbar"));
    }

    @Test
    public void dotSegmentsAndTraversalServlet() throws Exception {
        String uri = canonUri("DotSegmentsAndTraversalServlet");
        assertCanonDiagnostics(uri,
                err(89, "URL pattern '/../foo' must not contain a leading dot-dot segment or resolve above the root.", "ServletUriLeadingDotDotSegment", "/../foo"),
                err(89, "URL pattern '/foo/..;/bar' must not contain dot segments with parameters.", "ServletUriDotSegmentWithParam", "/foo/..;/bar"),
                err(89, "URL pattern '/foo/%2e%2e/bar' must not contain encoded dot segments.", "ServletUriEncodedDotSegment", "/foo/%2e%2e/bar"),
                err(89, "URL pattern '/;/foo/bar' must not contain empty segments with parameters.", "ServletUriEmptySegmentWithParam", "/;/foo/bar"));
    }

    @Test
    public void controlCharAndEncodingServlet() throws Exception {
        String uri = canonUri("ControlCharAndEncodingServlet");
        assertCanonDiagnostics(uri,
                err(104, "URL pattern '/foo%00/bar' must not contain control characters.", "ServletUriContainsControlChar", "/foo%00/bar"),
                err(104, "URL pattern '/foo%XX/bar' contains an invalid percent-encoding sequence.", "ServletUriInvalidPercentEncoding", "/foo%XX/bar"),
                err(104, "URL pattern '/foo%E2%82/bar' contains a malformed UTF-8 sequence.", "ServletUriDecodeError", "/foo%E2%82/bar"),
                err(104, "URL pattern '/foo\t/bar' must not contain control characters.", "ServletUriContainsControlChar", "/foo\t/bar"));
    }

    @Test
    public void moreCanonicalizationServlet() throws Exception {
        String uri = canonUri("MoreCanonicalizationServlet");
        assertCanonDiagnostics(uri,
                err(79, "URL pattern '/a%09b' must not contain control characters.", "ServletUriContainsControlChar", "/a%09b"),
                err(79, "URL pattern '/a%7Fb' must not contain control characters.", "ServletUriContainsControlChar", "/a%7Fb"),
                err(79, "URL pattern '/a%' contains an invalid percent-encoding sequence.", "ServletUriInvalidPercentEncoding", "/a%"),
                err(79, "URL pattern '/.;/x' must not contain dot segments with parameters.", "ServletUriDotSegmentWithParam", "/.;/x"),
                err(79, "URL pattern '/a/../../b' must not contain a leading dot-dot segment or resolve above the root.", "ServletUriLeadingDotDotSegment", "/a/../../b"));
    }
}
