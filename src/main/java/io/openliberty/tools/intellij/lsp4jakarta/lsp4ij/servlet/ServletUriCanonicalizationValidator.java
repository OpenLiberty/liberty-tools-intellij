/*******************************************************************************
 * Copyright (c) 2026 IBM Corporation and others.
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
package io.openliberty.tools.intellij.lsp4jakarta.lsp4ij.servlet;

import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiArrayInitializerMemberValue;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiNameValuePair;
import io.openliberty.tools.intellij.lsp4jakarta.lsp4ij.Messages;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Validates URI path patterns in {@code @WebServlet} and {@code @WebFilter} annotations
 * for canonicalization violations in accordance with Jakarta Servlet 6.0/6.1 specification
 * (Sections 3.5.2, 3.5.3, and 12.2).
 */
public final class ServletUriCanonicalizationValidator {

    private static final Pattern INVALID_PERCENT_PATTERN = Pattern.compile("%(?![0-9A-Fa-f]{2})");
    private static final Pattern ENCODED_DOT_PATTERN = Pattern.compile("(?i)(%2e)");

    private ServletUriCanonicalizationValidator() {}

    /**
     * Validates URL patterns declared on {@code @WebServlet} or {@code @WebFilter} annotations.
     *
     * @param annotation  the servlet or filter annotation
     * @param diagnostics the diagnostics accumulator list
     * @param factory     creates a diagnostic for the given message, code, pattern and severity
     */
    public static void validatePatterns(PsiAnnotation annotation, List<Diagnostic> diagnostics,
                                        DiagnosticFactory factory) {
        List<String> allPatterns = getPatternValues(annotation);
        for (String pattern : allPatterns) {
            validateSinglePattern(pattern, diagnostics, factory);
        }
    }

    /**
     * Creates a diagnostic for a URL pattern violation.
     */
    @FunctionalInterface
    public interface DiagnosticFactory {
        Diagnostic create(String message, String code, String pattern, DiagnosticSeverity severity);
    }

    /**
     * Collects the URL patterns declared in the {@code urlPatterns} and {@code value} members.
     * Compile-time constants (e.g. {@code Paths.API} or {@code Paths.API + "/v1"}) are validated by their value.
     */
    private static List<String> getPatternValues(PsiAnnotation annotation) {
        List<String> patterns = new ArrayList<>();
        for (PsiNameValuePair pair : annotation.getParameterList().getAttributes()) {
            String name = pair.getName();
            // A single-member annotation has no explicit name, which means 'value'
            if (name == null || ServletConstants.URL_PATTERNS.equals(name) || ServletConstants.VALUE.equals(name)) {
                collectPatterns(pair.getValue(), patterns);
            }
        }
        return patterns;
    }

    /**
     * Adds the String value of the expression, or of each element if it is an array initializer.
     * Expressions that are not String compile-time constants are skipped.
     */
    private static void collectPatterns(PsiAnnotationMemberValue value, List<String> patterns) {
        if (value instanceof PsiArrayInitializerMemberValue array) {
            for (PsiAnnotationMemberValue element : array.getInitializers()) {
                collectPatterns(element, patterns);
            }
        } else if (value instanceof PsiExpression expr) {
            Object constant = JavaPsiFacade.getInstance(expr.getProject()).getConstantEvaluationHelper()
                    .computeConstantExpression(expr);
            if (constant instanceof String s) {
                patterns.add(s);
            }
        }
    }

    /**
     * Validates a single URL pattern against Jakarta Servlet canonicalization rules.
     */
    private static void validateSinglePattern(String pattern, List<Diagnostic> diagnostics,
                                              DiagnosticFactory factory) {
        if (pattern == null || pattern.isEmpty()) {
            // Empty string is valid context root mapping per §12.2
            return;
        }

        boolean isExtensionMapping = pattern.startsWith(ServletConstants.EXTENSION_MAPPING_PREFIX);

        // §3.5.2 Rejecting Suspicious Sequences: Leading slash / Section 12.2 Mapping Rules
        if (!pattern.startsWith(ServletConstants.FORWARD_SLASH) && !isExtensionMapping) {
            report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_MISSING_LEADING_SLASH, pattern);
        }

        // §3.5.2 Rejecting Suspicious Sequences: URI Fragment (#)
        if (pattern.contains(ServletConstants.HASH)) {
            report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_CONTAINS_FRAGMENT, pattern);
        }

        // §3.5.2 Rejecting Suspicious Sequences: Query String Delimiter (?) / Section 12.2
        if (pattern.contains(ServletConstants.QUESTION_MARK)) {
            report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_CONTAINS_QUERY_STRING, pattern);
        }

        // §3.5.2 Rejecting Suspicious Sequences: Backslash (\ or %5C)
        if (pattern.contains(ServletConstants.BACKSLASH) || containsIgnoreCase(pattern, "%5c")) {
            report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_CONTAINS_BACKSLASH, pattern);
        }

        // §3.5.2 Rejecting Suspicious Sequences: Encoded Forward Slash (%2F)
        if (containsIgnoreCase(pattern, "%2f")) {
            report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_ENCODED_SLASH, pattern);
        }

        boolean reportedControlChar = false;
        // §3.5.2 Rejecting Suspicious Sequences: Encoded and Raw Control Characters
        if (hasRawControlCharacters(pattern)) {
            report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_CONTAINS_CONTROL_CHAR, pattern);
            reportedControlChar = true;
        }

        // §3.5.2 Rejecting Suspicious Sequences: Invalid Percent-Encoding & UTF-8 Decoding Errors
        validatePercentEncodingAndDecodedContent(pattern, diagnostics, factory, reportedControlChar);

        // Section 12.2: Spring Glob Pattern (/**)
        if (pattern.contains(ServletConstants.SPRING_GLOB_PATTERN)) {
            report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_SPRING_GLOB_PATTERN, pattern,
                    DiagnosticSeverity.Warning);
        }

        // Section 12.2: Misplaced Wildcard (*)
        if (hasMisplacedWildcard(pattern)) {
            report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_MISPLACED_WILDCARD, pattern);
        }

        // §3.5.2 Rejecting Suspicious Sequences: Segment-level analysis
        validateSegments(pattern, diagnostics, factory);
    }

    private static boolean hasRawControlCharacters(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                return true;
            }
        }
        return false;
    }

    private static void validatePercentEncodingAndDecodedContent(String pattern, List<Diagnostic> diagnostics,
                                                                 DiagnosticFactory factory,
                                                                 boolean alreadyReportedControlChar) {
        if (!pattern.contains(ServletConstants.PERCENT)) {
            return;
        }

        if (INVALID_PERCENT_PATTERN.matcher(pattern).find()) {
            report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_INVALID_PERCENT_ENCODING, pattern);
            return;
        }

        // Decode percent-encoded byte sequence with UTF-8
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            int i = 0;
            while (i < pattern.length()) {
                int cp = pattern.codePointAt(i);
                if (cp == '%') {
                    int b = Integer.parseInt(pattern.substring(i + 1, i + 3), 16);
                    buffer.write(b);
                    i += 3;
                } else {
                    byte[] charBytes = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8);
                    buffer.write(charBytes, 0, charBytes.length);
                    i += Character.charCount(cp);
                }
            }
            byte[] bytes = buffer.toByteArray();
            CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder();
            decoder.onMalformedInput(CodingErrorAction.REPORT);
            decoder.onUnmappableCharacter(CodingErrorAction.REPORT);
            String decoded = decoder.decode(ByteBuffer.wrap(bytes)).toString();

            // Check if decoded content has control characters (if not already reported on raw pattern)
            if (!alreadyReportedControlChar && hasRawControlCharacters(decoded)) {
                report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_CONTAINS_CONTROL_CHAR, pattern);
            }
        } catch (CharacterCodingException | IllegalArgumentException e) {
            report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_DECODE_ERROR, pattern);
        }
    }

    private static boolean hasMisplacedWildcard(String pattern) {
        if (!pattern.contains("*") || pattern.contains(ServletConstants.SPRING_GLOB_PATTERN)) {
            return false;
        }
        if (pattern.startsWith(ServletConstants.EXTENSION_MAPPING_PREFIX)) {
            // Extension mapping: only one * allowed at the beginning
            return pattern.indexOf('*', 2) != -1;
        }
        if (pattern.endsWith(ServletConstants.PATH_MAPPING_SUFFIX)) {
            // Path mapping ending in /*
            // Valid if no other * appears before the last character
            return pattern.indexOf('*') != pattern.length() - 1;
        }
        return true;
    }

    private static void validateSegments(String pattern, List<Diagnostic> diagnostics, DiagnosticFactory factory) {
        // Strip fragment and query before segment parsing
        String cleanPath = pattern;
        int fragmentIdx = cleanPath.indexOf(ServletConstants.HASH);
        if (fragmentIdx != -1) {
            cleanPath = cleanPath.substring(0, fragmentIdx);
        }
        int queryIdx = cleanPath.indexOf(ServletConstants.QUESTION_MARK);
        if (queryIdx != -1) {
            cleanPath = cleanPath.substring(0, queryIdx);
        }

        if (cleanPath.startsWith(ServletConstants.FORWARD_SLASH)) {
            cleanPath = cleanPath.substring(1);
        }

        String[] rawSegments = cleanPath.split(ServletConstants.FORWARD_SLASH, -1);
        List<String> normalizedStack = new ArrayList<>();
        boolean reportedLeadingDotDot = false;
        boolean reportedDotWithParam = false;
        boolean reportedEncodedDot = false;
        boolean reportedEmptyWithParam = false;

        for (int i = 0; i < rawSegments.length; i++) {
            String seg = rawSegments[i];
            boolean isLast = (i == rawSegments.length - 1);

            // §3.5.2 Rejecting Suspicious Sequences: Empty segment with parameters (/;/ or /;param/)
            if (!isLast && seg.startsWith(ServletConstants.SEMICOLON) && !reportedEmptyWithParam) {
                report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_EMPTY_SEGMENT_WITH_PARAM, pattern);
                reportedEmptyWithParam = true;
            }

            // §3.5.2 Rejecting Suspicious Sequences: Dot segments with parameters (/..;/ or /.;/)
            int semicolonIdx = seg.indexOf(ServletConstants.SEMICOLON);
            String segBeforeParam = semicolonIdx != -1 ? seg.substring(0, semicolonIdx) : seg;
            String segBeforeParamDecoded = ENCODED_DOT_PATTERN.matcher(segBeforeParam).replaceAll(".");

            if (semicolonIdx != -1) {
                if ((".".equals(segBeforeParam) || "..".equals(segBeforeParam)
                     || ".".equals(segBeforeParamDecoded) || "..".equals(segBeforeParamDecoded))
                    && !reportedDotWithParam) {
                    report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_DOT_SEGMENT_WITH_PARAM, pattern);
                    reportedDotWithParam = true;
                }
            }

            // §3.5.2 Rejecting Suspicious Sequences: Encoded dot segment (/%2e/ or /%2e%2e/)
            if (ENCODED_DOT_PATTERN.matcher(segBeforeParam).find()
                && (".".equals(segBeforeParamDecoded) || "..".equals(segBeforeParamDecoded))
                && !reportedEncodedDot) {
                report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_ENCODED_DOT_SEGMENT, pattern);
                reportedEncodedDot = true;
            }

            // §3.5.2 Rejecting Suspicious Sequences: Traversing above root (/../)
            if (".".equals(segBeforeParamDecoded)) {
                // remove dot segment
                continue;
            } else if ("..".equals(segBeforeParamDecoded)) {
                if (normalizedStack.isEmpty() && !reportedLeadingDotDot) {
                    report(diagnostics, factory, ServletConstants.DIAGNOSTIC_CODE_URI_LEADING_DOT_DOT_SEGMENT, pattern);
                    reportedLeadingDotDot = true;
                } else if (!normalizedStack.isEmpty()) {
                    normalizedStack.remove(normalizedStack.size() - 1);
                }
            } else if (!segBeforeParamDecoded.isEmpty()) {
                normalizedStack.add(segBeforeParamDecoded);
            }
        }
    }

    private static void report(List<Diagnostic> diagnostics, DiagnosticFactory factory, String code,
                               String pattern, DiagnosticSeverity severity) {
        // The message key is the diagnostic code
        diagnostics.add(factory.create(Messages.getMessage(code, pattern), code, pattern, severity));
    }

    private static void report(List<Diagnostic> diagnostics, DiagnosticFactory factory, String code,
                               String pattern) {
        report(diagnostics, factory, code, pattern, DiagnosticSeverity.Error);
    }

    private static boolean containsIgnoreCase(String str, String search) {
        if (str == null || search == null) {
            return false;
        }
        return str.toLowerCase(Locale.ROOT).contains(search.toLowerCase(Locale.ROOT));
    }
}
