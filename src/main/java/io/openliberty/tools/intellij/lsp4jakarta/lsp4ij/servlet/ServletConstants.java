/*******************************************************************************
 * Copyright (c) 2020, 2026 IBM Corporation, Pengyu Xiong and others.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *     IBM Corporation, Pengyu Xiong - initial API and implementation
 *******************************************************************************/

package io.openliberty.tools.intellij.lsp4jakarta.lsp4ij.servlet;

public class ServletConstants {

    /* @WEBListener */
    public static final String WEB_LISTENER_FQ_NAME = "jakarta.servlet.annotation.WebListener";
    public static final String SERVLET_CONTEXT_LISTENER_FQ_NAME = "jakarta.servlet.ServletContextListener";
    public static final String SERVLET_CONTEXT_ATTRIBUTE_LISTENER_FQ_NAME = "jakarta.servlet.ServletContextAttributeListener";
    public static final String SERVLET_REQUEST_LISTENER_FQ_NAME = "jakarta.servlet.ServletRequestListener";
    public static final String SERVLET_REQUEST_ATTRIBUTE_LISTENER_FQ_NAME = "jakarta.servlet.ServletRequestAttributeListener";
    public static final String HTTP_SESSION_LISTENER_FQ_NAME = "jakarta.servlet.http.HttpSessionListener";
    public static final String HTTP_SESSION_ATTRIBUTE_LISTENER_FQ_NAME = "jakarta.servlet.http.HttpSessionAttributeListener";
    public static final String HTTP_SESSION_ID_LISTENER_FQ_NAME = "jakarta.servlet.http.HttpSessionIdListener";

    /* @WEBServlet */
    public static final String WEB_SERVLET_FQ_NAME = "jakarta.servlet.annotation.WebServlet";
    public static final String HTTP_SERVLET = "HttpServlet";

    /* @DeclareRoles */
    public static final String DECLARE_ROLES_FQ_NAME = "jakarta.annotation.security.DeclareRoles";
    public static final String SERVLET_FQ_NAME = "jakarta.servlet.Servlet";

    /* @WEBFilter */
    public static final String WEBFILTER_FQ_NAME = "jakarta.servlet.annotation.WebFilter";
    public static final String FILTER = "Filter";
    public static final String FILTER_FQ_NAME = "jakarta.servlet.Filter";

    /* Annotation Member Value names */
    public static final String URL_PATTERNS = "urlPatterns";
    public static final String VALUE = "value";
    public static final String SERVLET_NAMES = "servletNames";

    /* Diagnostics fields constants */
    public static final String DIAGNOSTIC_SOURCE = "jakarta-servlet";
    public static final String DIAGNOSTIC_CODE = "ExtendHttpServlet";
    public static final String DIAGNOSTIC_CODE_MISSING_ATTRIBUTE = "CompleteHttpServletAttributes";
    public static final String DIAGNOSTIC_CODE_DUPLICATE_ATTRIBUTES = "InvalidHttpServletAttribute";
    public static final String DIAGNOSTIC_CODE_FILTER = "ImplementFilter";
    public static final String DIAGNOSTIC_CODE_FILTER_MISSING_ATTRIBUTE = "CompleteWebFilterAttributes";
    public static final String DIAGNOSTIC_CODE_FILTER_DUPLICATE_ATTRIBUTES = "InvalidWebFilterAttribute";
    public static final String DIAGNOSTIC_CODE_LISTENER = "ImplementListener";

    /* URI Path Canonicalization diagnostic codes */
    public static final String DIAGNOSTIC_CODE_URI_MISSING_LEADING_SLASH = "ServletUriMissingLeadingSlash";
    public static final String DIAGNOSTIC_CODE_URI_CONTAINS_FRAGMENT = "ServletUriContainsFragment";
    public static final String DIAGNOSTIC_CODE_URI_LEADING_DOT_DOT_SEGMENT = "ServletUriLeadingDotDotSegment";
    public static final String DIAGNOSTIC_CODE_URI_ENCODED_SLASH = "ServletUriEncodedSlash";
    public static final String DIAGNOSTIC_CODE_URI_DOT_SEGMENT_WITH_PARAM = "ServletUriDotSegmentWithParam";
    public static final String DIAGNOSTIC_CODE_URI_ENCODED_DOT_SEGMENT = "ServletUriEncodedDotSegment";
    public static final String DIAGNOSTIC_CODE_URI_CONTAINS_BACKSLASH = "ServletUriContainsBackslash";
    public static final String DIAGNOSTIC_CODE_URI_CONTAINS_CONTROL_CHAR = "ServletUriContainsControlChar";
    public static final String DIAGNOSTIC_CODE_URI_INVALID_PERCENT_ENCODING = "ServletUriInvalidPercentEncoding";
    public static final String DIAGNOSTIC_CODE_URI_EMPTY_SEGMENT_WITH_PARAM = "ServletUriEmptySegmentWithParam";
    public static final String DIAGNOSTIC_CODE_URI_DECODE_ERROR = "ServletUriDecodeError";
    public static final String DIAGNOSTIC_CODE_URI_CONTAINS_QUERY_STRING = "ServletUriContainsQueryString";
    public static final String DIAGNOSTIC_CODE_URI_MISPLACED_WILDCARD = "ServletUriMisplacedWildcard";
    public static final String DIAGNOSTIC_CODE_URI_SPRING_GLOB_PATTERN = "ServletUriSpringGlobPattern";

    /* URI Path Canonicalization constants */
    public static final String FORWARD_SLASH = "/";
    public static final String PERCENT = "%";
    public static final String BACKSLASH = "\\";
    public static final String HASH = "#";
    public static final String QUESTION_MARK = "?";
    public static final String SEMICOLON = ";";
    public static final String EXTENSION_MAPPING_PREFIX = "*.";
    public static final String SPRING_GLOB_PATTERN = "/**";
    public static final String PATH_MAPPING_SUFFIX = "/*";
}
