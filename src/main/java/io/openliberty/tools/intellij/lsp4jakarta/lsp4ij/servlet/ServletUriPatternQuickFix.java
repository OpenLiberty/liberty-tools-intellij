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

import com.google.gson.JsonPrimitive;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiTreeUtil;
import io.openliberty.tools.intellij.lsp4jakarta.lsp4ij.JDTUtils;
import io.openliberty.tools.intellij.lsp4jakarta.lsp4ij.Messages;
import io.openliberty.tools.intellij.lsp4jakarta.lsp4ij.codeAction.proposal.ServletPatternTransformationProposal;
import io.openliberty.tools.intellij.lsp4mp4ij.psi.core.java.codeaction.IJavaCodeActionParticipant;
import io.openliberty.tools.intellij.lsp4mp4ij.psi.core.java.codeaction.JavaCodeActionContext;
import io.openliberty.tools.intellij.lsp4mp4ij.psi.core.java.codeaction.JavaCodeActionResolveContext;
import io.openliberty.tools.intellij.lsp4mp4ij.psi.core.java.corrections.proposal.ChangeCorrectionProposal;
import io.openliberty.tools.intellij.util.ExceptionUtil;
import org.eclipse.lsp4j.CodeAction;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4mp.commons.codeaction.CodeActionResolveData;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.logging.Logger;

/**
 * Consolidated QuickFix participant for Jakarta Servlet URL pattern transformations:
 * <ul>
 * <li>{@link ServletConstants#DIAGNOSTIC_CODE_URI_MISSING_LEADING_SLASH}: add a leading '/'</li>
 * <li>{@link ServletConstants#DIAGNOSTIC_CODE_URI_CONTAINS_FRAGMENT}: remove the fragment</li>
 * <li>{@link ServletConstants#DIAGNOSTIC_CODE_URI_CONTAINS_QUERY_STRING}: remove the query string</li>
 * <li>{@link ServletConstants#DIAGNOSTIC_CODE_URI_SPRING_GLOB_PATTERN}: replace a trailing '/**' with '/*'</li>
 * </ul>
 */
public class ServletUriPatternQuickFix implements IJavaCodeActionParticipant {

    private static final Logger LOGGER = Logger.getLogger(ServletUriPatternQuickFix.class.getName());
    private static final String DATA_PATTERN = "pattern";
    private static final String DATA_DIAGNOSTIC_CODE = "diagnosticCode";

    @Override
    public String getParticipantId() {
        return ServletUriPatternQuickFix.class.getName();
    }

    @Override
    public List<? extends CodeAction> getCodeActions(JavaCodeActionContext context, Diagnostic diagnostic) {
        if (diagnostic.getCode() == null || diagnostic.getCode().getLeft() == null) {
            return Collections.emptyList();
        }

        String diagnosticCode = diagnostic.getCode().getLeft();
        String label = getLabel(diagnosticCode);
        UnaryOperator<String> transformer = getTransformer(diagnosticCode);
        if (label == null || transformer == null) {
            return Collections.emptyList();
        }

        Map<String, Object> extendedData = new HashMap<>();
        extendedData.put(DATA_DIAGNOSTIC_CODE, diagnosticCode);

        String pattern = getPattern(diagnostic.getData());
        if (pattern != null) {
            // A pattern held in a constant has no string literal to rewrite, so no fix is offered
            if (!ServletPatternTransformationProposal.hasLiteral(getAnnotation(context.getCoveringNode()), pattern)) {
                return Collections.emptyList();
            }
            // An unchanged result is a no-op, and an empty one would silently turn the pattern into a
            // context-root mapping, so no fix is offered in either case
            String result = transformer.apply(pattern);
            if (result.isEmpty() || result.equals(pattern)) {
                return Collections.emptyList();
            }
            extendedData.put(DATA_PATTERN, pattern);
        }

        return Collections.singletonList(
                JDTUtils.createCodeAction(context, diagnostic, label, getParticipantId(), extendedData));
    }

    @Override
    public CodeAction resolveCodeAction(JavaCodeActionResolveContext context) {
        CodeAction toResolve = context.getUnresolved();
        CodeActionResolveData data = (CodeActionResolveData) toResolve.getData();
        UnaryOperator<String> transformer = getTransformer((String) data.getExtendedDataEntry(DATA_DIAGNOSTIC_CODE));
        PsiAnnotation annotation = getAnnotation(context.getCoveringNode());
        if (transformer == null || annotation == null) {
            return toResolve;
        }

        String label = toResolve.getTitle();
        String targetPattern = data.getExtendedDataEntry(DATA_PATTERN) instanceof String s ? s : null;
        ChangeCorrectionProposal proposal = new ServletPatternTransformationProposal(label,
                context.getSource().getCompilationUnit(), context.getASTRoot(), annotation, 0,
                transformer, targetPattern);

        ExceptionUtil.executeWithWorkspaceEditHandling(context, proposal, toResolve, LOGGER,
                "Unable to create workspace edit for servlet pattern transformation");
        return toResolve;
    }

    private static String getPattern(Object raw) {
        if (raw instanceof JsonPrimitive p && p.isString()) {
            return p.getAsString();
        }
        return raw instanceof String s ? s : null;
    }

    private static PsiAnnotation getAnnotation(PsiElement node) {
        return PsiTreeUtil.getParentOfType(node, PsiAnnotation.class, false);
    }

    private static String getLabel(String diagnosticCode) {
        return switch (diagnosticCode) {
            case ServletConstants.DIAGNOSTIC_CODE_URI_MISSING_LEADING_SLASH -> Messages.getMessage("PrefixSlashToUrlPattern");
            case ServletConstants.DIAGNOSTIC_CODE_URI_CONTAINS_FRAGMENT -> Messages.getMessage("RemoveFragmentFromUrlPattern");
            case ServletConstants.DIAGNOSTIC_CODE_URI_CONTAINS_QUERY_STRING -> Messages.getMessage("RemoveQueryStringFromUrlPattern");
            case ServletConstants.DIAGNOSTIC_CODE_URI_SPRING_GLOB_PATTERN -> Messages.getMessage("ReplaceGlobInUrlPattern");
            default -> null;
        };
    }

    private static UnaryOperator<String> getTransformer(String diagnosticCode) {
        if (diagnosticCode == null) {
            return null;
        }
        return switch (diagnosticCode) {
            case ServletConstants.DIAGNOSTIC_CODE_URI_MISSING_LEADING_SLASH ->
                    old -> (!old.startsWith(ServletConstants.FORWARD_SLASH)
                            && !old.startsWith(ServletConstants.EXTENSION_MAPPING_PREFIX)
                            && !old.isEmpty()) ? ServletConstants.FORWARD_SLASH + old : old;
            case ServletConstants.DIAGNOSTIC_CODE_URI_CONTAINS_FRAGMENT ->
                    old -> old.contains(ServletConstants.HASH) ? old.substring(0, old.indexOf(ServletConstants.HASH)) : old;
            case ServletConstants.DIAGNOSTIC_CODE_URI_CONTAINS_QUERY_STRING ->
                    old -> old.contains(ServletConstants.QUESTION_MARK) ? old.substring(0, old.indexOf(ServletConstants.QUESTION_MARK)) : old;
            case ServletConstants.DIAGNOSTIC_CODE_URI_SPRING_GLOB_PATTERN ->
                    old -> old.endsWith(ServletConstants.SPRING_GLOB_PATTERN)
                            ? old.substring(0, old.length() - ServletConstants.SPRING_GLOB_PATTERN.length())
                              + ServletConstants.PATH_MAPPING_SUFFIX
                            : old;
            default -> null;
        };
    }
}
