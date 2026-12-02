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
package io.openliberty.tools.intellij.lsp4jakarta.lsp4ij.codeAction.proposal;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiArrayInitializerMemberValue;
import com.intellij.psi.PsiElementFactory;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiNameValuePair;
import io.openliberty.tools.intellij.lsp4jakarta.lsp4ij.servlet.ServletConstants;
import io.openliberty.tools.intellij.lsp4mp4ij.psi.core.java.corrections.proposal.Change;
import io.openliberty.tools.intellij.lsp4mp4ij.psi.core.java.corrections.proposal.ChangeCorrectionProposal;
import org.eclipse.lsp4j.CodeActionKind;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * CodeAction proposal to transform or sanitize URL pattern string literals in
 * {@code @WebServlet} or {@code @WebFilter} annotations.
 */
public class ServletPatternTransformationProposal extends ChangeCorrectionProposal {

    private final PsiFile sourceCU;
    private final PsiFile invocationNode;
    private final PsiAnnotation annotation;
    private final UnaryOperator<String> transformer;
    private final String targetPattern;

    /**
     * @param label          the label for the code action
     * @param sourceCU       the source compilation unit
     * @param invocationNode the compilation unit that holds the annotation to modify
     * @param annotation     the {@code @WebServlet}/{@code @WebFilter} annotation
     * @param relevance      the relevance of the proposal
     * @param transformer    maps the old pattern to the new one
     * @param targetPattern  only literals equal to this value are rewritten, or all of them if null
     */
    public ServletPatternTransformationProposal(String label, PsiFile sourceCU, PsiFile invocationNode,
                                                PsiAnnotation annotation, int relevance,
                                                UnaryOperator<String> transformer, String targetPattern) {
        super(label, CodeActionKind.QuickFix, relevance);
        this.sourceCU = sourceCU;
        this.invocationNode = invocationNode;
        this.annotation = annotation;
        this.transformer = transformer;
        this.targetPattern = targetPattern;
    }

    /**
     * Returns whether the annotation declares a string literal equal to {@code pattern} in its
     * {@code value} or {@code urlPatterns} member, i.e. whether this proposal can edit it.
     * A pattern coming from a constant reference has no literal to rewrite.
     *
     * @param annotation the {@code @WebServlet}/{@code @WebFilter} annotation, may be null
     * @param pattern    the URL pattern value to look for
     */
    public static boolean hasLiteral(PsiAnnotation annotation, String pattern) {
        return getLiterals(annotation).stream().anyMatch(l -> pattern.equals(l.getValue()));
    }

    /**
     * Returns the string literals declared directly in the {@code value} and {@code urlPatterns} members.
     */
    private static List<PsiLiteralExpression> getLiterals(PsiAnnotation annotation) {
        List<PsiLiteralExpression> literals = new ArrayList<>();
        if (annotation == null) {
            return literals;
        }
        for (PsiNameValuePair pair : annotation.getParameterList().getAttributes()) {
            String name = pair.getName();
            // A single-member annotation has no explicit name, which means 'value'
            if (name == null || ServletConstants.URL_PATTERNS.equals(name) || ServletConstants.VALUE.equals(name)) {
                collectLiterals(pair.getValue(), literals);
            }
        }
        return literals;
    }

    private static void collectLiterals(PsiAnnotationMemberValue value, List<PsiLiteralExpression> literals) {
        if (value instanceof PsiArrayInitializerMemberValue array) {
            for (PsiAnnotationMemberValue element : array.getInitializers()) {
                collectLiterals(element, literals);
            }
        } else if (value instanceof PsiLiteralExpression literal && literal.getValue() instanceof String) {
            literals.add(literal);
        }
    }

    @Override
    public Change getChange() {
        if (annotation != null) {
            PsiElementFactory factory = JavaPsiFacade.getElementFactory(annotation.getProject());
            for (PsiLiteralExpression literal : getLiterals(annotation)) {
                String oldValue = (String) literal.getValue();
                if (targetPattern != null && !targetPattern.equals(oldValue)) {
                    continue;
                }
                String newValue = transformer.apply(oldValue);
                if (newValue.equals(oldValue)) {
                    continue;
                }
                literal.replace(factory.createExpressionFromText(
                        "\"" + StringUtil.escapeStringCharacters(newValue) + "\"", annotation));
            }
        }
        Document changed = invocationNode.getViewProvider().getDocument();
        return new Change(sourceCU.getViewProvider().getDocument(), changed);
    }
}
