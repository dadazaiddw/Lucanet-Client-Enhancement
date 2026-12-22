package cn.lucanet.enhancement.exit;

import java.util.*;
import java.util.regex.*;
import javax.swing.text.*;

/** Editable Java template text and linked fields in the original Swing document. */
final class JavaLiveTemplates {
    static final Map<String,String> TEMPLATES=new LinkedHashMap<>();
    static final Set<String> LOOPS=Set.of("fori","iter","itar","ritar","itli","itco","itit","iten","itm");
    private static final Pattern SLOT=Pattern.compile("\\$\\{([a-zA-Z][\\w]*):([^}]*)}|\\$END\\$");
    static {
        put("main psvm","public static void main(String[] args) {\n    $END$\n}");
        put("sout","System.out.println(${value:});$END$");
        put("serr","System.err.println(${value:});$END$");
        put("souf","System.out.printf(\"${format:}\"${args:});$END$");
        put("soutv","System.out.println(\"${value:value} = \" + ${value:value});$END$");
        put("soutp","System.out.println(${parameters:\"\"});$END$");
        put("soutm","System.out.println(\"${method:method}\");$END$");
        put("soutc","System.out::println$END$");put("serrc","System.err::println$END$");
        put("fori","for (int ${index:i} = 0; ${index:i} < ${limit:}; ${index:i}++) {\n    $END$\n}");
        put("iter","for (${type:Object} ${item:item} : ${items:items}) {\n    $END$\n}");
        put("itar","for (int ${index:i} = 0; ${index:i} < ${array:array}.length; ${index:i}++) {\n    ${type:Object} ${item:item} = ${array:array}[${index:i}];\n    $END$\n}");
        put("ritar","for (int ${index:i} = ${array:array}.length - 1; ${index:i} >= 0; ${index:i}--) {\n    ${type:Object} ${item:item} = ${array:array}[${index:i}];\n    $END$\n}");
        put("itli","for (int ${index:i} = 0; ${index:i} < ${list:list}.size(); ${index:i}++) {\n    ${type:Object} ${item:item} = ${list:list}.get(${index:i});\n    $END$\n}");
        put("itco","for (java.util.Iterator<${type:Object}> ${iterator:iterator} = ${collection:collection}.iterator(); ${iterator:iterator}.hasNext();) {\n    ${type:Object} ${item:item} = ${iterator:iterator}.next();\n    $END$\n}");
        put("itit","while (${iterator:iterator}.hasNext()) {\n    ${type:Object} ${item:item} = ${iterator:iterator}.next();\n    $END$\n}");
        put("iten","while (${enumeration:enumeration}.hasMoreElements()) {\n    ${type:Object} ${item:item} = ${enumeration:enumeration}.nextElement();\n    $END$\n}");
        put("itm","for (java.util.Map.Entry<${keyType:Object}, ${valueType:Object}> ${entry:entry} : ${map:map}.entrySet()) {\n    ${keyType:Object} ${key:key} = ${entry:entry}.getKey();\n    ${valueType:Object} ${value:value} = ${entry:entry}.getValue();\n    $END$\n}");
        put("ifn","if (${value:value} == null) {\n    $END$\n}");put("inn","if (${value:value} != null) {\n    $END$\n}");
        put("inst","if (${value:value} instanceof ${type:Object}) {\n    ${type:Object} ${name:instance} = (${type:Object}) ${value:value};\n    $END$\n}");
        put("lazy","if (${value:value} == null) {\n    ${value:value} = new ${type:Object}(${args:});\n    $END$\n}");
        put("psf","public static final $END$");put("prsf","private static final $END$");
        put("psfi","public static final int ${name:VALUE} = ${value:0};$END$");
        put("psfs","public static final String ${name:VALUE} = \"${value:}\";$END$");put("St","String$END$");
        put("thr","throw new ${type:RuntimeException}(${args:});$END$");
        put("toar","${collection:collection}.toArray(new ${type:Object}[0])$END$");
        put("lst","${array:array}[${array:array}.length - 1]$END$");
        put("mn","${value:value} = Math.min(${value:value}, ${other:0});$END$");
        put("mx","${value:value} = Math.max(${value:value}, ${other:0});$END$");
        // Language constructs remain subject to the JDK that actually runs the script.
        put("twr","try (${type:java.io.InputStream} ${resource:in} = ${expression:null}) {\n    $END$\n}");
        put("lambda","${parameter:value} -> ${expression:value}$END$");
        put("record","record ${name:Point}(${components:int x, int y}) {}$END$");
        put("switchx","switch (${value:value}) {\n    case ${label:0} -> ${result:0};\n    default -> ${fallback:0};\n}$END$");
        put("pattern","if (${value:value} instanceof ${type:String} ${name:text}) {\n    $END$\n}");
    }
    private static void put(String keys,String body){for(String key:keys.split(" "))TEMPLATES.put(key,body);}
    static String key(JTextComponent text){return key(text.getText(),text.getCaretPosition());}
    static String key(String source,int end){int start=end;while(start>0&&Character.isJavaIdentifierPart(source.charAt(start-1)))start--;return source.substring(start,end);}
    static boolean eligible(String source,int start,String key){
        return eligible(source,start,key,JavaEditing.codeAt(source,start));
    }
    static boolean eligible(String source,int start,String key,boolean code){
        if(!code||start>0&&source.charAt(start-1)=='.')return false;
        String masked=JavaEditing.mask(source.substring(0,start));
        Deque<Integer> blocks=new ArrayDeque<>();for(int i=0;i<masked.length();i++){if(masked.charAt(i)=='{')blocks.push(i);else if(masked.charAt(i)=='}'&&!blocks.isEmpty())blocks.pop();}
        boolean member=false;
        if(!blocks.isEmpty()){int at=blocks.peek(),from=Math.max(masked.lastIndexOf('}',at-1),Math.max(masked.lastIndexOf('{',at-1),masked.lastIndexOf(';',at-1)))+1;member=Pattern.compile("(?s).*\\b(class|interface|enum|record)\\s+.*").matcher(masked.substring(from,at)).matches();}
        if(Set.of("main","psvm","psf","prsf","psfi","psfs").contains(key))return member;
        if(Set.of("St","soutc","serrc","toar","lst","lambda","record","switchx").contains(key))return true;
        return !member;
    }
    static Session expand(JTextComponent text,String key){
        return expand(text,key,"");
    }
    static Session expand(JTextComponent text,String key,String signature){
        String source=text.getText();int end=text.getCaretPosition(),start=end-key.length();String body=TEMPLATES.get(key);
        if(body==null||start<0||!source.regionMatches(start,key,0,key.length()))return null;
        return expand(text,key,signature,body,start,end);
    }
    static Session expand(JTextComponent text,String key,String signature,String body,int start,int end){
        String source=text.getText();if(!eligible(source,start,key))return null;
        if(key.equals("soutp")||key.equals("soutm")){
            String fallback=body;body=methodOutput(source,start,key,fallback);
            if(body.equals(fallback)&&!signature.isBlank()){String nativeMethod=signature+" {\n";body=methodOutput(nativeMethod,nativeMethod.length(),key,fallback);}
        }
        body=uniqueDeclarations(source,key,body);
        String leading=source.substring(JavaEditing.lineStart(source,start),start);String indent=leading.substring(0,leading.length()-leading.stripLeading().length());
        String nl=source.contains("\r\n")?"\r\n":"\n";body=body.replace("\n",nl+indent);
        Expansion expansion=parse(body);JavaEditing.replaceLiteral(text,start,end,expansion.text);
        Session session=new Session(start,expansion);session.loop=LOOPS.contains(key);session.select(text);return session;
    }
    private static String uniqueDeclarations(String source,String key,String body){
        String names;
        switch(key){
            case "fori":names="index";break;
            case "itar":case "ritar":case "itli":names="index item";break;
            case "iter":case "itit":case "iten":names="item";break;
            case "itco":names="iterator item";break;
            case "itm":names="entry key value";break;
            case "inst":case "psfi":case "psfs":case "pattern":case "record":names="name";break;
            case "twr":names="resource";break;
            default:return body;
        }
        Set<String> occupied=new HashSet<>();Matcher words=Pattern.compile("[\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*").matcher(JavaEditing.mask(source));while(words.find())occupied.add(words.group());
        for(String name:names.split(" ")){Matcher slots=SLOT.matcher(body);while(slots.find())if(name.equals(slots.group(1))){String original=slots.group(2),replacement=JavaPostfixTemplates.unique(original,occupied);occupied.add(replacement);body=body.replace("${"+name+":"+original+"}","${"+name+":"+replacement+"}");break;}}
        return body;
    }
    private static String methodOutput(String source,int start,String key,String fallback){
        String code=JavaEditing.mask(source.substring(0,start));Deque<Integer> scopes=new ArrayDeque<>();for(int i=0;i<code.length();i++){if(code.charAt(i)=='{')scopes.push(i);else if(code.charAt(i)=='}'&&!scopes.isEmpty())scopes.pop();}
        Matcher method=Pattern.compile("([\\w$]+)\\s*\\(([^()]*)\\)\\s*(?:throws[^{}]+)?\\{").matcher(code);
        String name=null,args=null;while(method.find())if(scopes.contains(method.end()-1)&&!Set.of("if","for","while","switch","catch","synchronized").contains(method.group(1))){name=method.group(1);args=method.group(2);}
        if(name==null)return fallback;
        if(key.equals("soutm")){Matcher type=Pattern.compile("\\b(?:class|interface|enum|record)\\s+([\\w$]+)[^{}]*\\{").matcher(code);String owner="";while(type.find())if(scopes.contains(type.end()-1))owner=type.group(1)+".";return "System.out.println(\""+owner+name+"\");$END$";}
        List<String> parameters=new ArrayList<>();int depth=0,begin=0;for(int i=0;i<args.length();i++){char c=args.charAt(i);if(c=='<')depth++;else if(c=='>')depth--;else if(c==','&&depth==0){parameters.add(args.substring(begin,i));begin=i+1;}}parameters.add(args.substring(begin));
        List<String> values=new ArrayList<>();for(String arg:parameters){Matcher m=Pattern.compile("([\\w$]+)\\s*(?:\\[\\s*]\\s*)*$").matcher(arg);if(m.find())values.add("\""+m.group(1)+" = \" + "+m.group(1));}
        return "System.out.println("+(values.isEmpty()?"\"\"":String.join(" + \", \" + ",values))+");$END$";
    }
    static final class Slot {final String name;int start,end;Slot(String name,int start,int end){this.name=name;this.start=start;this.end=end;}}
    static final class Expansion {String text;int end;final List<Slot> slots=new ArrayList<>();}
    static Expansion parse(String body){
        Expansion result=new Expansion();StringBuilder text=new StringBuilder();Matcher m=SLOT.matcher(body);int from=0;result.end=-1;
        while(m.find()){text.append(body,from,m.start());if(m.group(1)==null)result.end=text.length();else{int start=text.length();text.append(m.group(2));result.slots.add(new Slot(m.group(1),start,text.length()));}from=m.end();}
        result.text=text.append(body.substring(from)).toString();if(result.end<0)result.end=result.text.length();return result;
    }
    /** Tab commits mirrored variables in one native undo group, then selects the next variable. */
    static final class Session {
        final List<Slot> slots;final List<String> names=new ArrayList<>();int index,finish;boolean internal,valid=true;
        boolean loop;
        static Session loop(int start,int body,String name,String offsets){
            Expansion expansion=new Expansion();expansion.end=body;
            for(String value:offsets.split(",")){int offset=Integer.parseInt(value);expansion.slots.add(new Slot("loop",offset,offset+name.length()));}
            Session session=new Session(start,expansion);session.loop=true;return session;
        }
        Session(int offset,Expansion expansion){slots=expansion.slots;finish=offset+expansion.end;for(Slot slot:slots){slot.start+=offset;slot.end+=offset;if(!names.contains(slot.name))names.add(slot.name);}}
        Slot active(){if(index<0||index>=names.size())return null;for(Slot slot:slots)if(slot.name.equals(names.get(index)))return slot;return null;}
        boolean contains(JTextComponent text){Slot slot=active();return valid&&slot!=null&&text.getSelectionStart()>=slot.start&&text.getSelectionEnd()<=slot.end;}
        void changed(int offset,int length,boolean insert){
            if(!valid)return;Slot active=active();int delta=insert?length:-length;
            if(!internal&&(active==null||offset<active.start||offset>active.end||!insert&&offset+length>active.end)){valid=false;return;}
            for(Slot slot:slots){if(slot==active&&!internal)slot.end+=delta;else if(slot.start>=offset){slot.start+=delta;slot.end+=delta;}else if(slot.end>=offset)slot.end+=delta;}
            if(finish>=offset)finish+=delta;
        }
        void select(JTextComponent text){Slot slot=active();if(slot==null){text.setCaretPosition(Math.min(finish,text.getDocument().getLength()));valid=false;}else text.select(slot.start,slot.end);}
        void next(JTextComponent text,int direction){
            if(!contains(text)){valid=false;return;}Slot active=active();
            try{String value=text.getDocument().getText(active.start,active.end-active.start);
                if(active.name.equals("loop")&&!JavaEditing.validIdentifier(value)){select(text);return;}
                internal=true;
                for(int i=slots.size()-1;i>=0;i--){Slot slot=slots.get(i);if(slot!=active&&slot.name.equals(active.name)){
                    int from=slot.start,to=slot.end;
                    if(text.getDocument().getText(from,to-from).equals(value))continue;
                    JavaEditing.replaceLiteral(text,from,to,value);
                    slot.start=from;slot.end=from+value.length();
                }}
            }catch(BadLocationException stale){valid=false;}finally{internal=false;}
            index=Math.max(0,index+direction);select(text);
        }
    }
}
