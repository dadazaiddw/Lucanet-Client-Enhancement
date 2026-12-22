package cn.lucanet.enhancement.exit;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A standalone Lucanet statement. Its receiver need not exist in Java yet. */
final class JavaCollectionTemplate {
    private static final Map<String,String> KINDS=Map.of("lnlist","List","lnset","Set","lnmap","Map");
    private static final Pattern HEAD=Pattern.compile("([ \\t]*)(\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*)\\.(lnlist|lnset|lnmap)(?=\\.|;|\\s|$)");
    private static final Pattern MODIFIER=Pattern.compile("\\.(clear(?:\\(\\))?|f|nf)$");
    final int start,end;
    final String name,variable,kind,type,insert;
    final Set<String> typeNames;
    final boolean addField,explicitField,clear;

    private JavaCollectionTemplate(Matcher head,int end,String types,Set<String> names,boolean addField,
            boolean explicitField,boolean clear,String separator) {
        start=head.start(2);
        this.end=end;
        name=head.group(2);
        variable=new String(Character.toChars(Character.toUpperCase(name.codePointAt(0))))+name.substring(Character.charCount(name.codePointAt(0)));
        kind=KINDS.get(head.group(3));
        type=kind+"<"+types+">";
        typeNames=names;
        this.addField=addField;
        this.explicitField=explicitField;
        this.clear=clear;
        insert=(addField?name:type+" "+name)+" = get"+variable+"();"+(clear?separator+head.group(1)+name+".clear();":"");
    }

    static JavaCollectionTemplate parse(String source,int caret) {
        return parse(source,caret,"");
    }

    // Complete a prefix in memory. The undo record must contain the user's actual input.
    static JavaCollectionTemplate parse(String source,int caret,String addition) {
        if(!addition.isEmpty()){
            source=source.substring(0,caret)+addition+source.substring(caret);
            caret+=addition.length();
        }
        int line=JavaEditing.lineStart(source,caret),limit=JavaEditing.lineEnd(source,caret);
        if(caret>limit||source.indexOf(".ln",line)<0)return null;
        Matcher head=HEAD.matcher(source).region(line,caret);
        if(!head.lookingAt()||!JavaEditing.validIdentifier(head.group(2))||!JavaEditing.codeAt(source,line))return null;
        int end=caret;
        // The paired closing parenthesis may still be to the right of the caret.
        if(end<limit&&source.charAt(end)==')'&&source.startsWith(".clear(",end-7))end++;
        if(end<limit&&source.charAt(end)==';')end++;
        String tail=source.substring(end,limit).stripLeading();
        if(!tail.isEmpty()&&!tail.startsWith("//")&&!tail.startsWith("/*"))return null;
        String args=source.substring(head.end(),end).stripTrailing();
        if(args.endsWith(";"))args=args.substring(0,args.length()-1).stripTrailing();
        Modifiers modifiers=new Modifiers(args);
        args=modifiers.types;

        Types types=new Types(args);
        String first=types.nextOrString();
        String parameters=head.group(3).equals("lnmap")?first+","+types.nextOrString():first;
        if(!types.done())throw invalid();
        return new JavaCollectionTemplate(head,end-addition.length(),parameters,types.names,modifiers.addField,
                modifiers.explicitField,modifiers.clear,JavaEditing.separator(source,limit));
    }

    static List<Map<String,String>> suggestions(String source,int caret){
        int line=JavaEditing.lineStart(source,caret),dot=source.indexOf('.',line);
        if(dot<0||dot>=caret||!JavaEditing.validIdentifier(source.substring(line,dot).stripLeading()))return List.of();
        String suffix=source.substring(dot+1,caret);
        List<Map<String,String>> rows=new ArrayList<>();
        if(suffix.indexOf('.')<0){
            for(String key:List.of("lnlist","lnset","lnmap"))
                if(key.startsWith(suffix))suggest(rows,source,caret,key,key.substring(suffix.length()));
        }else if(suffix.startsWith("ln")){
            String last=suffix.substring(suffix.lastIndexOf('.')+1);
            if(!last.isEmpty()&&!"clear".equals(last)&&"clear".startsWith(last))suggest(rows,source,caret,"clear","clear".substring(last.length()));
            else {
                suggest(rows,source,caret,suffix,"");
                try{
                    JavaCollectionTemplate current=parse(source,caret);
                    if(current!=null){
                        String separator=suffix.endsWith(".")?"":".";
                        if(!current.explicitField){
                            suggest(rows,source,caret,suffix+separator+"f",separator+"f");
                            suggest(rows,source,caret,suffix+separator+"nf",separator+"nf");
                        }
                        if(!current.clear)suggest(rows,source,caret,suffix+separator+"clear",separator+"clear");
                    }
                }catch(IllegalArgumentException incomplete){/* Wait for the remaining type arguments. */}
            }
        }
        return rows;
    }

    static boolean completingType(List<Map<String,String>> rows){
        return rows.stream().anyMatch(row->Boolean.parseBoolean(row.get("collectionType")));
    }

    static List<Map<String,String>> typeSuggestions(String source,int caret,String prefix,
            List<Map<String,String>> rows,List<Map<String,String>> types){
        List<Map<String,String>> result=new ArrayList<>();
        Map<String,String> typeRow=rows.stream().filter(row->Boolean.parseBoolean(row.get("collectionType"))).findFirst().orElse(null);
        if(typeRow==null)return result;
        String key=typeRow.get("name");
        Set<String> seen=new HashSet<>();
        for(Map<String,String> type:types){
            String name=type.get("name");
            if(!name.startsWith(prefix)||!seen.add(name))continue;
            String addition=name.substring(prefix.length());
            if(addition.isEmpty())result.add(typeRow);
            else suggest(result,source,caret,key+addition,addition);
            if(result.size()==30)break;
        }
        if(result.isEmpty())result.add(typeRow);
        return result;
    }

    private static void suggest(List<Map<String,String>> rows,String source,int caret,String key,String addition){
        try{
            JavaCollectionTemplate t=parse(source,caret,addition);
            if(t==null)return;
            String detail=t.type+" "+t.name+"  ·  变量 / "+t.kind+" / "+t.variable;
            if(!t.addField)detail+="  ·  局部变量";
            if(t.clear)detail+="  ·  清空";
            boolean typePrefix=addition.isEmpty()&&!t.explicitField&&!t.clear
                    &&key.lastIndexOf('.')>0&&JavaEditing.validIdentifier(key.substring(key.lastIndexOf('.')+1));
            Map<String,String> row=new HashMap<>();
            row.put("kind","postfix");row.put("name",key);row.put("label",key+"  "+detail);row.put("detail",detail);
            row.put("collection",addition);row.put("insert",t.insert);row.put("caret",String.valueOf(t.insert.length()));
            row.put("collectionType",String.valueOf(typePrefix));
            rows.add(row);
        }catch(IllegalArgumentException incomplete){/* Wait for the remaining type arguments. */}
    }

    private static final class Modifiers {
        String types;
        boolean addField=true,explicitField,clear;
        Modifiers(String value){
            types=value;
            while(true){
                Matcher matcher=MODIFIER.matcher(types);
                if(!matcher.find())return;
                String modifier=matcher.group(1);
                if(modifier.startsWith("clear")){
                    if(clear)throw invalid();
                    clear=true;
                }else{
                    boolean next=modifier.equals("f");
                    if(explicitField)throw invalid();
                    explicitField=true;
                    addField=next;
                }
                types=types.substring(0,matcher.start()).stripTrailing();
            }
        }
    }

    private static IllegalArgumentException invalid(){
        return new IllegalArgumentException("请检查集合泛型及后缀。List 和 Set 最多指定一个类型，Map 最多指定两个，.f、.nf 和 .clear 必须放在泛型后。");
    }

    // Dots separate the outer arguments. Inside <...> a dot belongs to a qualified type.
    private static final class Types {
        private final String text;
        private final Set<String> names=new LinkedHashSet<>();
        private int index;
        Types(String text){this.text=text;}
        boolean done(){return index==text.length();}
        String nextOrString(){
            if(done())return "String";
            if(!take("."))throw invalid();
            int start=index;
            type(0);
            return text.substring(start,index).trim();
        }
        private boolean take(String token){
            if(!text.startsWith(token,index))return false;
            index+=token.length();
            while(!done()&&Character.isWhitespace(text.charAt(index)))index++;
            return true;
        }
        private void type(int depth){
            if(depth>32)throw invalid();
            if(depth>0&&take("?")){
                if(!take("extends ")&&!take("super "))return;
            }
            boolean first=true;
            do {
                int begin=index;
                while(!done()&&Character.isJavaIdentifierPart(text.codePointAt(index)))index+=Character.charCount(text.codePointAt(index));
                String id=text.substring(begin,index);
                if(!JavaEditing.validIdentifier(id)||Set.of("clear","var","record","yield","sealed","permits").contains(id)
                        ||depth==0&&Set.of("f","nf").contains(id))throw invalid();
                while(!done()&&Character.isWhitespace(text.charAt(index)))index++;
                // A qualified nested argument such as java.time.Instant already names its package.
                if(first&&(!text.startsWith(".",index)||depth==0||Character.isUpperCase(id.codePointAt(0))))names.add(id);
                first=false;
                if(take("<")){
                    do{type(depth+1);}while(take(","));
                    if(!take(">"))throw invalid();
                }
            }while(depth>0&&take("."));
            while(take("["))if(!take("]"))throw invalid();
        }
    }
}
