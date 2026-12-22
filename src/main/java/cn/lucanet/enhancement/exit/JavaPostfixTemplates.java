package cn.lucanet.enhancement.exit;

import java.util.*;
import java.util.regex.*;

/** Postfix text construction, called only after javac has checked the receiver type. */
final class JavaPostfixTemplates {
    static final Set<String> KEYS=Set.of("new","sout","soutv","serr","souf","var","field","return","if","else","not","null","notnull","nn","reqnonnull","for","iter","fori","forr","while","switch","try","twr","throw","assert","synchronized","par","cast","castvar","opt","stream","toList","toSet","format","lambda");
    static boolean hasSuffix(String text){return hasSuffix(text,text.length());}
    static boolean hasSuffix(String text,int end){if(end>=2&&text.charAt(end-2)=='.'&&text.charAt(end-1)=='!')return true;int at=end;while(at>0&&Character.isJavaIdentifierPart(text.charAt(at-1)))at--;return at>0&&text.charAt(at-1)=='.'&&KEYS.contains(text.substring(at,end));}
    private static final Pattern SLOT = Pattern.compile("\\$\\{(expr|label|loop)}");
    static void add(Map<String,String[]> out,String type,String element,String indent,boolean statement,boolean reference,boolean iterable,boolean collection,boolean resource,boolean throwable,String declaration,Set<String> occupied){
        String e="${expr}";
        String block="\n"+indent+"    ",end="\n"+indent+"}";
        String value=unique("value",occupied),resourceName=unique("resource",occupied),exception=unique("e",occupied);
        boolean bool=type.equals("boolean")||type.equals("java.lang.Boolean"),array=type.endsWith("[]"),number=Set.of("byte","short","int","long","java.lang.Byte","java.lang.Short","java.lang.Integer","java.lang.Long").contains(type);
        if(type.equals("void")){put(out,"lambda","() -> "+e,"");if(statement)put(out,"try","try {"+block+e+";"+end+" catch (java.lang.Exception "+exception+") {"+block,end);return;}
        put(out,"par","("+e+")","");
        if(declaration!=null)put(out,"cast","("+declaration,") "+e);
        put(out,"lambda","() -> "+e,"");
        if(reference){put(out,"reqnonnull","java.util.Objects.requireNonNull("+e+")","");put(out,"opt","java.util.Optional.ofNullable("+e+")","");}
        else if(type.equals("int")||type.equals("long")||type.equals("double")){String box=type.equals("int")?"Int":type.equals("long")?"Long":"Double";put(out,"opt","java.util.Optional"+box+".of("+e+")","");}
        if(array&&(referenceArray(type)||Set.of("int[]","long[]","double[]").contains(type)))put(out,"stream","java.util.Arrays.stream("+e+")","");
        if(array&&referenceArray(type))put(out,"toList","java.util.Arrays.asList("+e+")","");
        if(collection){put(out,"toList","new java.util.ArrayList<>("+e+")","");put(out,"toSet","new java.util.HashSet<>("+e+")","");}
        if(type.equals("java.lang.String"))put(out,"format","java.lang.String.format("+e, ")");
        if(bool){put(out,"not","!("+e+")","");out.put("!",out.get("not"));if(statement){put(out,"if","if ("+e+") {"+block,end);put(out,"else","if (!("+e+")) {"+block,end);put(out,"while","while ("+e+") {"+block,end);put(out,"assert","assert "+e+";","");}}
        if(!statement)return;
        put(out,"sout","java.lang.System.out.println("+e+");","");put(out,"serr","java.lang.System.err.println("+e+");","");
        put(out,"soutv","java.lang.System.out.println(\"${label} = \" + "+e+");","");
        put(out,"souf","java.lang.System.out.printf(\"","\", "+e+");");
        put(out,"try","try {"+block+e+";"+end+" catch (java.lang.Exception "+exception+") {"+block,end);
        if(declaration!=null)put(out,"castvar","var "+value+" = ("+declaration,") "+e+";");
        if(throwable)put(out,"throw","throw "+e+";","");
        if(resource&&declaration!=null)put(out,"twr","try ("+declaration+" "+resourceName+" = "+e+") {"+block,end);
        if(reference){put(out,"null","if ("+e+" == null) {"+block,end);put(out,"nn","if ("+e+" != null) {"+block,end);out.put("notnull",out.get("nn"));put(out,"synchronized","synchronized ("+e+") {"+block,end);}
        String loopBody="\n"+indent+"\t";
        if(array||iterable){put(out,"for","for ("+element+" ${loop} : "+e+") {"+loopBody,end);out.put("iter",out.get("for"));}
        if(number){String counter=type.equals("long")||type.equals("java.lang.Long")?"long":"int";put(out,"fori","for ("+counter+" ${loop} = 0; ${loop} < "+e+"; ${loop}++) {"+loopBody,end);put(out,"forr","for ("+counter+" ${loop} = "+e+"; ${loop} > 0; ${loop}--) {"+loopBody,end);}
        if(Set.of("byte","short","int","char","java.lang.Byte","java.lang.Short","java.lang.Integer","java.lang.Character","java.lang.String").contains(type))put(out,"switch","switch ("+e+") {"+block+"default:"+block+"    ",block+"    break;"+end);
    }
    /** Resolve generated type references before interpolating user source. Offsets refer to the final document text. */
    static Map<String,String> render(String[] pieces,String expression,String loopName,String newline,JavaGeneratedNames names,boolean allowImports,String field) {
        Map<String,String> row=new LinkedHashMap<>();
        Set<String> imports=new TreeSet<>();
        StringJoiner offsets=new StringJoiner(",");
        StringBuilder text=new StringBuilder();
        for(int i=0;i<pieces.length;i++) {
            String piece=pieces[i];int from=0;
            Matcher slots=SLOT.matcher(piece);
            while(slots.find()) {
                text.append(names.shortenFragment(piece.substring(from,slots.start()),allowImports,imports).replace("\n",newline));
                switch(slots.group(1)) {
                    case "loop": offsets.add(String.valueOf(text.length()));text.append(loopName);break;
                    case "label": text.append(expression.replace("\\","\\\\").replace("\"","\\\"").replace("\r","\\r").replace("\n","\\n"));break;
                    default: text.append(expression);
                }
                from=slots.end();
            }
            text.append(names.shortenFragment(piece.substring(from),allowImports,imports).replace("\n",newline));
            if(i==0)row.put("caret",String.valueOf(text.length()));
        }
        row.put("insert",text.toString());
        if(field!=null)row.put("extraText",names.shortenFragment(field,allowImports,imports).replace("\n",newline));
        if(offsets.length()>0){row.put("loopName",loopName);row.put("loopOffsets",offsets.toString());}
        if(!imports.isEmpty())row.put("imports",String.join("\n",imports));
        return row;
    }
    static String unique(String base,Set<String> occupied){String name=base;for(int suffix=1;occupied.contains(name);suffix++)name=base+suffix;return name;}
    private static boolean referenceArray(String type){return type.endsWith("[][]")||!Set.of("boolean[]","byte[]","short[]","char[]","int[]","long[]","float[]","double[]").contains(type);}
    private static void put(Map<String,String[]> out,String key,String before,String after){out.put(key,new String[]{before,after});}
}
