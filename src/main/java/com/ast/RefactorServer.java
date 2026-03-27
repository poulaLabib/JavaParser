package com.ast;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Modifier;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.stmt.BlockStmt;
import com.github.javaparser.printer.lexicalpreservation.LexicalPreservingPrinter;
import io.javalin.Javalin;
import io.javalin.http.Context;

import java.util.Optional;

/**
 * Javalin HTTP server on port 8081 with a single POST /api/refactor endpoint.
 * Uses JavaParser AST to perform code refactoring actions.
 */
public class RefactorServer {

    private static final ObjectMapper mapper = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.ALWAYS);

    public static void main(String[] args) {
        int port = 8081;
        Javalin app = Javalin.create(config -> {
            config.plugins.enableCors(cors -> cors.add(it -> it.anyHost()));
        }).start(port);

        System.out.println("AST Refactor server running on http://localhost:" + port);

        app.post("/api/refactor", RefactorServer::handleRefactor);
    }

    // ─── Request / Response DTOs ─────────────────────────────────

    public static class RefactorRequest {
        public String action;
        public String className;
        public String methodName;
        public String newMethodName;
        public String returnType;
        public String paramName;
        public String paramType;
        public String newParamName;
        public String code;
        public String destinationCode;
        public String destinationClassName;
    }

    public static class RefactorResponse {
        public boolean success;
        public String code;
        public String destinationCode;
        public String error;

        static RefactorResponse ok(String code) {
            RefactorResponse r = new RefactorResponse();
            r.success = true;
            r.code = code;
            r.destinationCode = "";
            r.error = "";
            return r;
        }

        static RefactorResponse okTransfer(String sourceCode, String destCode) {
            RefactorResponse r = new RefactorResponse();
            r.success = true;
            r.code = sourceCode;
            r.destinationCode = destCode;
            r.error = "";
            return r;
        }

        static RefactorResponse fail(String error) {
            RefactorResponse r = new RefactorResponse();
            r.success = false;
            r.code = "";
            r.destinationCode = "";
            r.error = error;
            return r;
        }
    }

    // ─── Main Handler ────────────────────────────────────────────

    private static void handleRefactor(Context ctx) {
        try {
            RefactorRequest req = mapper.readValue(ctx.body(), RefactorRequest.class);

            if (req.code == null || req.code.isBlank()) {
                ctx.json(RefactorResponse.fail("'code' field is required"));
                return;
            }
            if (req.action == null || req.action.isBlank()) {
                ctx.json(RefactorResponse.fail("'action' field is required"));
                return;
            }

            CompilationUnit cu = StaticJavaParser.parse(req.code);
            LexicalPreservingPrinter.setup(cu);

            Optional<ClassOrInterfaceDeclaration> classDeclOpt =
                    (req.className != null && !req.className.isBlank())
                            ? cu.getClassByName(req.className)
                            : cu.findFirst(ClassOrInterfaceDeclaration.class);

            if (classDeclOpt.isEmpty()) {
                ctx.json(RefactorResponse.fail("Class '" + req.className + "' not found in source"));
                return;
            }

            ClassOrInterfaceDeclaration classDecl = classDeclOpt.get();

            String result;
            switch (req.action.toUpperCase()) {
                case "ADD_METHOD":
                    result = addMethod(cu, classDecl, req);
                    break;
                case "REMOVE_METHOD":
                    result = removeMethod(cu, classDecl, req);
                    break;
                case "RENAME_METHOD":
                    result = renameMethod(cu, classDecl, req);
                    break;
                case "ADD_PARAMETER":
                    result = addParameter(cu, classDecl, req);
                    break;
                case "REMOVE_PARAMETER":
                    result = removeParameter(cu, classDecl, req);
                    break;
                case "RENAME_PARAMETER":
                    result = renameParameter(cu, classDecl, req);
                    break;
                case "TRANSFER_METHOD":
                    // Special: returns both source and destination code
                    handleTransferMethod(ctx, cu, classDecl, req);
                    return;
                case "DELETE_CLASS":
                    result = deleteClass(cu, classDecl, req);
                    break;
                default:
                    ctx.json(RefactorResponse.fail("Unknown action: " + req.action));
                    return;
            }

            ctx.json(RefactorResponse.ok(result));

        } catch (Exception e) {
            ctx.json(RefactorResponse.fail("Parse/refactor error: " + e.getMessage()));
        }
    }

    // ─── ADD_METHOD ──────────────────────────────────────────────

    private static String addMethod(CompilationUnit cu,
                                    ClassOrInterfaceDeclaration classDecl,
                                    RefactorRequest req) {
        String retType = (req.returnType != null && !req.returnType.isBlank())
                ? req.returnType : "void";
        String name = req.methodName != null ? req.methodName : "newMethod";

        MethodDeclaration md = classDecl.addMethod(name, Modifier.Keyword.PUBLIC);
        md.setType(retType);
        md.setBody(new BlockStmt());

        return LexicalPreservingPrinter.print(cu);
    }

    // ─── REMOVE_METHOD ───────────────────────────────────────────

    private static String removeMethod(CompilationUnit cu,
                                       ClassOrInterfaceDeclaration classDecl,
                                       RefactorRequest req) {
        Optional<MethodDeclaration> method = classDecl.getMethodsByName(req.methodName)
                .stream().findFirst();
        if (method.isEmpty()) {
            throw new RuntimeException("Method '" + req.methodName + "' not found");
        }
        method.get().remove();
        return LexicalPreservingPrinter.print(cu);
    }

    // ─── RENAME_METHOD ───────────────────────────────────────────

    private static String renameMethod(CompilationUnit cu,
                                       ClassOrInterfaceDeclaration classDecl,
                                       RefactorRequest req) {
        Optional<MethodDeclaration> method = classDecl.getMethodsByName(req.methodName)
                .stream().findFirst();
        if (method.isEmpty()) {
            throw new RuntimeException("Method '" + req.methodName + "' not found");
        }
        method.get().setName(req.newMethodName);
        return LexicalPreservingPrinter.print(cu);
    }

    // ─── ADD_PARAMETER ───────────────────────────────────────────

    private static String addParameter(CompilationUnit cu,
                                       ClassOrInterfaceDeclaration classDecl,
                                       RefactorRequest req) {
        Optional<MethodDeclaration> method = classDecl.getMethodsByName(req.methodName)
                .stream().findFirst();
        if (method.isEmpty()) {
            throw new RuntimeException("Method '" + req.methodName + "' not found");
        }
        String pType = (req.paramType != null && !req.paramType.isBlank())
                ? req.paramType : "int";
        String pName = (req.paramName != null && !req.paramName.isBlank())
                ? req.paramName : "param";
        method.get().addParameter(pType, pName);
        return LexicalPreservingPrinter.print(cu);
    }

    // ─── REMOVE_PARAMETER ────────────────────────────────────────

    private static String removeParameter(CompilationUnit cu,
                                          ClassOrInterfaceDeclaration classDecl,
                                          RefactorRequest req) {
        Optional<MethodDeclaration> method = classDecl.getMethodsByName(req.methodName)
                .stream().findFirst();
        if (method.isEmpty()) {
            throw new RuntimeException("Method '" + req.methodName + "' not found");
        }
        boolean removed = false;
        for (Parameter p : method.get().getParameters()) {
            if (p.getNameAsString().equals(req.paramName)) {
                p.remove();
                removed = true;
                break;
            }
        }
        if (!removed) {
            throw new RuntimeException("Parameter '" + req.paramName +
                    "' not found in method '" + req.methodName + "'");
        }
        return LexicalPreservingPrinter.print(cu);
    }

    // ─── RENAME_PARAMETER ────────────────────────────────────────

    private static String renameParameter(CompilationUnit cu,
                                          ClassOrInterfaceDeclaration classDecl,
                                          RefactorRequest req) {
        Optional<MethodDeclaration> method = classDecl.getMethodsByName(req.methodName)
                .stream().findFirst();
        if (method.isEmpty()) {
            throw new RuntimeException("Method '" + req.methodName + "' not found");
        }
        boolean renamed = false;
        for (Parameter p : method.get().getParameters()) {
            if (p.getNameAsString().equals(req.paramName)) {
                p.setName(req.newParamName);
                renamed = true;
                break;
            }
        }
        if (!renamed) {
            throw new RuntimeException("Parameter '" + req.paramName +
                    "' not found in method '" + req.methodName + "'");
        }
        return LexicalPreservingPrinter.print(cu);
    }

    // ─── DELETE_CLASS ──────────────────────────────────────────

    private static String deleteClass(CompilationUnit cu,
                                      ClassOrInterfaceDeclaration classDecl,
                                      RefactorRequest req) {
        classDecl.remove();
        return LexicalPreservingPrinter.print(cu);
    }

    // ─── TRANSFER_METHOD (full) ────────────────────────────────

    private static void handleTransferMethod(Context ctx,
                                              CompilationUnit srcCu,
                                              ClassOrInterfaceDeclaration srcClass,
                                              RefactorRequest req) {
        // Validate destination code is provided
        if (req.destinationCode == null || req.destinationCode.isBlank()) {
            ctx.json(RefactorResponse.fail("'destinationCode' is required for TRANSFER_METHOD"));
            return;
        }
        if (req.destinationClassName == null || req.destinationClassName.isBlank()) {
            ctx.json(RefactorResponse.fail("'destinationClassName' is required for TRANSFER_METHOD"));
            return;
        }

        // 1) Find and clone the method from source
        Optional<MethodDeclaration> srcMethod = srcClass.getMethodsByName(req.methodName)
                .stream().findFirst();
        if (srcMethod.isEmpty()) {
            ctx.json(RefactorResponse.fail("Method '" + req.methodName + "' not found in source class"));
            return;
        }

        MethodDeclaration methodClone = srcMethod.get().clone();

        // 2) Remove method from source
        srcMethod.get().remove();
        String updatedSourceCode = LexicalPreservingPrinter.print(srcCu);

        // 3) Parse destination and add the cloned method
        CompilationUnit destCu = StaticJavaParser.parse(req.destinationCode);
        LexicalPreservingPrinter.setup(destCu);

        Optional<ClassOrInterfaceDeclaration> destClassOpt =
                destCu.getClassByName(req.destinationClassName);
        if (destClassOpt.isEmpty()) {
            ctx.json(RefactorResponse.fail("Destination class '" + req.destinationClassName + "' not found"));
            return;
        }

        destClassOpt.get().addMember(methodClone);
        String updatedDestCode = LexicalPreservingPrinter.print(destCu);

        // 4) Return both
        ctx.json(RefactorResponse.okTransfer(updatedSourceCode, updatedDestCode));
    }

    // ─── TRANSFER_METHOD (legacy, unused) ────────────────────────────────────────

    private static String transferMethod(CompilationUnit cu,
                                         ClassOrInterfaceDeclaration classDecl,
                                         RefactorRequest req) {
        // This is now unused — transfer is handled directly in handleRefactor
        // to return both source and destination code.
        throw new RuntimeException("Use TRANSFER_METHOD through the main handler");
    }
}
