import org.eclipse.jdt.core.dom.*;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

public class Main {
    // Base directory for input/output files
    private static final String BASE_DIR = ".." + File.separator + ".." + File.separator + "difftastic" + File.separator + "Files" + File.separator;
    
    // Custom PrintStream to capture output
    private static StringBuilder logBuffer = new StringBuilder();
    private static PrintStream originalOut;
    private static PrintStream originalErr;

    private static final DateTimeFormatter LOG_TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private static void logWithTimestamp(String message) {
        String location = StackWalker.getInstance()
                .walk(stream -> stream.skip(1).findFirst()
                        .map(frame -> frame.getFileName() + ":" + frame.getLineNumber())
                        .orElse("?:?"));
        System.out.println("[" + LocalDateTime.now().format(LOG_TIME_FORMAT) + " " + location + "] "
                + message);
    }

    // Edges in the name resolution graph
    static class Edge {
        String from;
        String to;
        int fromId;
        int toId;  // May be -1 if binding doesn't have a corresponding node

        public Edge(String from, String to, int fromId, int toId) {
            this.from = from;
            this.to = to;
            this.fromId = fromId;
            this.toId = toId;
        }
    }

    static class FileDetails {
        String fileName;
        List<Edge> nameResEdges;
        Map<String, Object> syntax;

        public FileDetails(String fileName, List<Edge> nameResEdges, Map<String, Object> syntax) {
            this.fileName = fileName;
            this.nameResEdges = nameResEdges;
            this.syntax = syntax;
        }
    }

    public static void main(String[] args) {
        try {
            // Set up logging
            setupLogging();
            logWithTimestamp("main: start");

            File base = new File(BASE_DIR);
            System.out.println("Base absolute path: " + base.getAbsolutePath());
            // Two directories for LHS and RHS comparison
            String lhsSourceDir = BASE_DIR + "lhs";
            String rhsSourceDir = BASE_DIR + "rhs";

            // Process LHS files
            List<String> lhsJavaFiles = getAllJavaFiles(new File(lhsSourceDir));
            java.util.Collections.sort(lhsJavaFiles);  // Sort for consistent ordering
            FilesResult lhsResult = processFiles(lhsJavaFiles, 1);
            List<FileDetails> lhsFilesDetails = lhsResult.filesDetails;

            // Process RHS files (need both before assigning IDs)
            int lastLhsUniqueId = SyntaxVisitor.getLastUniqueId();
            List<String> rhsJavaFiles = getAllJavaFiles(new File(rhsSourceDir));
            java.util.Collections.sort(rhsJavaFiles);  // Sort for consistent ordering
            FilesResult rhsResult = processFiles(rhsJavaFiles, lastLhsUniqueId + 1);
            List<FileDetails> rhsFilesDetails = rhsResult.filesDetails;
//!!!
            // Prepare output structures
            List<Edge> lhsNameResEdges = new ArrayList<>();
            List<Edge> rhsNameResEdges = new ArrayList<>();
            Map<String, Object> lhsSyntaxes = new java.util.LinkedHashMap<>();
            Map<String, Object> rhsSyntaxes = new java.util.LinkedHashMap<>();
            Map<String, Object> lhsOutput = new java.util.LinkedHashMap<>();
            Map<String, Object> rhsOutput = new java.util.LinkedHashMap<>();

            // Collect LHS data
            for (FileDetails fileDetails : lhsFilesDetails) {
                lhsNameResEdges.addAll(fileDetails.nameResEdges);
                String fileName = new File(fileDetails.fileName).getName();
                lhsSyntaxes.put(fileName, fileDetails.syntax);
            }

            // Collect RHS data
            for (FileDetails fileDetails : rhsFilesDetails) {
                rhsNameResEdges.addAll(fileDetails.nameResEdges);
                String fileName = new File(fileDetails.fileName).getName();
                rhsSyntaxes.put(fileName, fileDetails.syntax);
            }

            // Assign IDs in interleaved order
            int[] idCounter = {1};
            java.util.Iterator<Map.Entry<String, Object>> lhsIter = lhsSyntaxes.entrySet().iterator();
            java.util.Iterator<Map.Entry<String, Object>> rhsIter = rhsSyntaxes.entrySet().iterator();
            
            // order breaks if there are added files- TODO
            while (lhsIter.hasNext() && rhsIter.hasNext()) {
                idCounter[0] = 1;
                // Assign IDs to LHS file
                Map.Entry<String, Object> lhsEntry = lhsIter.next();
                if (lhsEntry.getValue() instanceof Map) {
                    assignDFSIds((Map<String, Object>) lhsEntry.getValue(), idCounter);
                }
                
                // Assign IDs to corresponding RHS file
                Map.Entry<String, Object> rhsEntry = rhsIter.next();
                if (rhsEntry.getValue() instanceof Map) {
                    assignDFSIds((Map<String, Object>) rhsEntry.getValue(), idCounter);
                }
            }

            lhsOutput.put("nameResEdges", lhsNameResEdges);
            rhsOutput.put("nameResEdges", rhsNameResEdges);
            lhsOutput.put("syntax", lhsSyntaxes);
            rhsOutput.put("syntax", rhsSyntaxes);
            lhsOutput.put("fakeNodes", lhsResult.fakeNodeIds);
            rhsOutput.put("fakeNodes", rhsResult.fakeNodeIds);

            // Stream JSON directly to files to avoid huge in-memory strings
            Gson gson = new GsonBuilder().setPrettyPrinting().create();

            // Save LHS JSON to file
            try (FileWriter file = new FileWriter(BASE_DIR + "lhs.json")) {
                gson.toJson(lhsOutput, file);
                System.out.println("\nLHS JSON saved to: " + BASE_DIR + "lhs.json");
            } catch (IOException e) {
                System.err.println("\nError saving LHS JSON to file: " + e.getMessage());
            }

            // Save RHS JSON to file
            try (FileWriter file = new FileWriter(BASE_DIR + "rhs.json")) {
                gson.toJson(rhsOutput, file);
                System.out.println("\nRHS JSON saved to: " + BASE_DIR + "rhs.json");
            } catch (IOException e) {
                System.err.println("\nError saving RHS JSON to file: " + e.getMessage());
            }
//!!!
            executeScript("Shell", "bash", 
                "../../difftastic/diffmagic.sh");
        //!!!    
            executeScript("Python", 
                "python",
                ".." + File.separator + ".." + File.separator +
                "diffmagic" + File.separator + "novel_components.py");

            executeScript("Python (precompute diffs)",
                "python",
                ".." + File.separator + ".." + File.separator +
                "diffmagic" + File.separator + "precompute_diffs.py");

        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            logWithTimestamp("main: end");
            // Save log and restore original streams
            saveLogAndRestore();
        }
    }
    
    private static void setupLogging() {
        // Store original streams
        originalOut = System.out;
        originalErr = System.err;
        
        // Create custom PrintStream that writes to both console and buffer
        PrintStream teeOut = new PrintStream(originalOut) {
            @Override
            public void println(String x) {
                originalOut.println(x);
                logBuffer.append(x).append(System.lineSeparator());
            }
            
            @Override
            public void print(String s) {
                originalOut.print(s);
                logBuffer.append(s);
            }
        };
        
        PrintStream teeErr = new PrintStream(originalErr) {
            @Override
            public void println(String x) {
                originalErr.println(x);
                logBuffer.append("ERROR: ").append(x).append(System.lineSeparator());
            }
            
            @Override
            public void print(String s) {
                originalErr.print(s);
                logBuffer.append("ERROR: ").append(s);
            }
        };
        
        // Replace system streams
        System.setOut(teeOut);
        System.setErr(teeErr);
    }
    
    private static void executeScript(String scriptType, String executable, String scriptPath) {
        logWithTimestamp("executeScript: start - " + scriptType);
        try {
            System.out.println("\n=== Executing " + scriptType + " Script ===");
            System.out.println("Executable: " + executable);
            System.out.println("Script path: " + scriptPath);
            
            ProcessBuilder processBuilder = new ProcessBuilder(executable, scriptPath);
            processBuilder.redirectErrorStream(true);
            
            Process process = processBuilder.start();
            
            // Capture and print the script output
            java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(process.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                System.out.println("[" + scriptType + "] " + line);
            }
            
            int exitCode = process.waitFor();
            System.out.println(scriptType + " script completed with exit code: " + exitCode);
            
            if (exitCode != 0) {
                System.err.println("Warning: " + scriptType + " script exited with non-zero status");
            }
        } catch (IOException e) {
            System.err.println("Error executing " + scriptType + " script: " + e.getMessage());
            System.err.println("Make sure the executable is available and the script path is correct");
        } catch (InterruptedException e) {
            System.err.println(scriptType + " script execution was interrupted: " + e.getMessage());
            Thread.currentThread().interrupt();
        } finally {
            logWithTimestamp("executeScript: end - " + scriptType);
        }
    }
    
    private static void saveLogAndRestore() {
        // Restore original streams first
        System.setOut(originalOut);
        System.setErr(originalErr);
        
        // Save log to file
        try (FileWriter logFile = new FileWriter(BASE_DIR + "log.txt")) {
            logFile.write(logBuffer.toString());
            System.out.println("\nLog saved to: " + BASE_DIR + "log.txt");
        } catch (IOException e) {
            System.err.println("\nError saving log to file: " + e.getMessage());
        }
    }
    
    // Recursively collect all .java files in a directory
    public static List<String> getAllJavaFiles(File directory) {
        logWithTimestamp("getAllJavaFiles: start - " + directory.getAbsolutePath());
        List<String> javaFiles = new ArrayList<>();
        
        if (!directory.exists()) {
            System.err.println("Warning: Directory does not exist: " + directory.getAbsolutePath());
            logWithTimestamp("getAllJavaFiles: end - " + directory.getAbsolutePath() + " (0 files)");
            return javaFiles;
        }
        
        if (!directory.isDirectory()) {
            System.err.println("Warning: Path is not a directory: " + directory.getAbsolutePath());
            logWithTimestamp("getAllJavaFiles: end - " + directory.getAbsolutePath() + " (0 files)");
            return javaFiles;
        }
        
        File[] files = directory.listFiles();
        if (files == null) {
            System.err.println("Warning: Cannot access directory contents: " + directory.getAbsolutePath());
            logWithTimestamp("getAllJavaFiles: end - " + directory.getAbsolutePath() + " (0 files)");
            return javaFiles;
        }
        
        // Sort files for consistent ordering
        java.util.Arrays.sort(files);
        
        for (File file : files) {
            if (file.isDirectory()) {
                javaFiles.addAll(getAllJavaFiles(file));
            } else if (file.getName().endsWith(".java")) {
                javaFiles.add(file.getAbsolutePath());
            }
        }
        logWithTimestamp("getAllJavaFiles: end - " + directory.getAbsolutePath()
                + " (" + javaFiles.size() + " files)");
        return javaFiles;
    }
    
    private static class FilesResult {
    	List<FileDetails> filesDetails;
    	List<String> fakeNodeIds;
    }
    
    // Helper method to process files with batch parsing approach
    private static FilesResult processFiles(
            List<String> javaFiles,
            int startUniqueId) throws Exception {
        logWithTimestamp("processFiles: start (files=" + javaFiles.size()
                + ", startUniqueId=" + startUniqueId + ")");
        try {
        List<FileDetails> filesDetails = new ArrayList<>();

        // Classpath setup
        String[] classpathEntries = { System.getProperty("java.home") + File.separator + "lib" + File.separator + "rt.jar" };
        String[] sourcepathEntries = { new File(javaFiles.get(0)).getParent() };

        SyntaxVisitor.setStartingUniqueId(startUniqueId);

        // Prepare arrays for batch compilation
        String[] sourceFilePaths = javaFiles.toArray(new String[0]);
        String[] sourceEncodings = new String[javaFiles.size()];
        for (int i = 0; i < sourceEncodings.length; i++) {
            sourceEncodings[i] = "UTF-8";
        }
        
        // Encoding array for sourcepath entries (not source files)
        String[] sourcepathEncodings = new String[sourcepathEntries.length];
        for (int i = 0; i < sourcepathEncodings.length; i++) {
            sourcepathEncodings[i] = "UTF-8";
        }

        // Set up compiler options
        Map<String, String> options = new HashMap<>();
        options.put("org.eclipse.jdt.core.compiler.source", "24");
        options.put("org.eclipse.jdt.core.compiler.codegen.targetPlatform", "24");
        options.put("org.eclipse.jdt.core.compiler.compliance", "24");

        // BATCH PARSING: Parse all compilation units together
        System.out.println("\nBatch parsing all compilation units...");
        
        ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
        parser.setKind(ASTParser.K_COMPILATION_UNIT);
        parser.setResolveBindings(true);
        parser.setBindingsRecovery(true);
        parser.setEnvironment(classpathEntries, sourcepathEntries, sourcepathEncodings, true);
        parser.setCompilerOptions(options);

        // Store compilation units in order
        final List<CompilationUnit> compilationUnits = new ArrayList<>();
        final Map<String, Integer> filePathToIndex = new HashMap<>();
        
        // Build index mapping
        for (int i = 0; i < sourceFilePaths.length; i++) {
            filePathToIndex.put(sourceFilePaths[i], i);
            compilationUnits.add(null); // placeholder
        }

        FileASTRequestor requestor = new FileASTRequestor() {
            @Override
            public void acceptAST(String sourceFilePath, CompilationUnit ast) {
                Integer index = filePathToIndex.get(sourceFilePath);
                if (index != null) {
                    compilationUnits.set(index, ast);
                    System.out.println("Parsed: " + new File(sourceFilePath).getName() + " (index: " + index + ")");
                } else {
                    System.err.println("Warning: Received AST for unknown file: " + sourceFilePath);
                }
            }
        };

        // Perform batch parsing - use sourceEncodings for the source files
        parser.createASTs(sourceFilePaths, sourceEncodings, new String[0], requestor, null);

        // Verify all compilation units were created
        for (int i = 0; i < compilationUnits.size(); i++) {
            if (compilationUnits.get(i) == null) {
                System.err.println("Error: Failed to parse " + sourceFilePaths[i]);
                throw new RuntimeException("Failed to parse file: " + sourceFilePaths[i]);
            }
        }

        // Create EdgeAdder with all compilation units
        EdgeAdder edgeAdder = new EdgeAdder(compilationUnits);

        // PROCESS: Resolve bindings and create syntax trees
        System.out.println("\nProcessing parsed compilation units...");
        for (int i = 0; i < javaFiles.size(); i++) {
            String filePath = javaFiles.get(i);
            CompilationUnit compilationUnit = compilationUnits.get(i);
            
            // Read source for syntax visitor
            char[] source = new String(Files.readAllBytes(Paths.get(filePath))).toCharArray();
            
            // Add edges for this compilation unit
            edgeAdder.addEdgesForCompilationUnit(compilationUnit);

            // Create syntax tree for this compilation unit
            SyntaxVisitor syntaxVisitor = new SyntaxVisitor(compilationUnit, source);
            compilationUnit.accept(syntaxVisitor);
            Map<String, Object> syntax = syntaxVisitor.syntaxMap;

            filesDetails.add(new FileDetails(filePath, edgeAdder.getNameResEdges(), syntax));
            System.out.println("Processed: " + new File(filePath).getName() + " (" + edgeAdder.getNameResEdges().size() + " edges)");
        }
        
        FilesResult res = new FilesResult();
        res.filesDetails = filesDetails;
        res.fakeNodeIds = edgeAdder.getFakeNodeUids();

        return res;
        } finally {
            logWithTimestamp("processFiles: end");
        }
    }
    
    private static void assignDFSIds(Map<String, Object> node, int[] idCounter) {
        assignDFSIds(node, idCounter, true);
    }

    private static void assignDFSIds(Map<String, Object> node, int[] idCounter, boolean rootCall) {
        if (rootCall) {
            logWithTimestamp("assignDFSIds: start");
        }
        try {
        if (node == null) {
            return;
        }
        
        // Only assign ID if not already assigned
        if (!node.containsKey("id")) {
            node.put("id", idCounter[0]++);
        }
        
        // Add nodeClass if not present
        if (!node.containsKey("nodeClass")) {
            node.put("nodeClass", "Structural");
        }
        
        // Add uniqueId if not present (random positive 64-bit number)
        if (!node.containsKey("uniqueId")) {
            Random random = new Random();
            // Generate a positive random long by clearing the sign bit
            // This gives us a random number in the range [0, Long.MAX_VALUE]
            long uniqueId = random.nextLong() & Long.MAX_VALUE;
            node.put("uniqueId", uniqueId);
        }
        
        // Recursively assign IDs to children in DFS order
        Object childrenObj = node.get("children");
        if (childrenObj instanceof List) {
            List<?> children = (List<?>) childrenObj;
            for (Object child : children) {
                if (child instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> childMap = (Map<String, Object>) child;
                    // Recursively process this child completely before moving to next sibling
                    assignDFSIds(childMap, idCounter, false);
                }
            }
        }
        } finally {
            if (rootCall) {
                logWithTimestamp("assignDFSIds: end");
            }
        }
    }
}