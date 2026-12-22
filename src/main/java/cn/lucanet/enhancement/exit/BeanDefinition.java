package cn.lucanet.enhancement.exit;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static cn.lucanet.enhancement.exit.BeanDefinition.Option.*;

/** Each option selects fields by identity so renames and row deletion keep selections intact. */
final class BeanDefinition {
    enum Option {
        CONSTRUCTOR("Constructor"), GETTER("Getter"), SETTER("Setter"),
        EQUALITY("equals and hashCode"), STRING("toString"), BUILDER("Builder");
        final String label;
        Option(String label) { this.label=label; }
    }

    static final class Field {
        static final List<String> VISIBILITIES=List.of(
                "public","public static","public static final","public final",
                "private","private static","private static final","private final",
                "protected","protected static","protected static final","protected final",
                "package","package static","package static final","package final");
        String name,type,visibility="private",value="",prefix="";
        private String originalText,originalSource;
        final Set<Option> selected=EnumSet.allOf(Option.class);
        Field(String name,String type) { this.name=name;this.type=type; }

        boolean isStatic() { return visibility.contains("static"); }
        boolean isFinal() { return visibility.contains("final"); }
        boolean isString() { return type.equals("String")||type.equals("java.lang.String"); }

        static String visibilityLabel(String input) {
            String access=input.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+"," ");
            switch(access) {
                case "":case "default":return "package";
                case "static":case "static final":case "final":return "package "+access;
                default:return access;
            }
        }

        void loadValue(Map<String,String> member) {
            value=member.getOrDefault("value","");
            if(isString()) {
                // Keep the original spelling of untouched literals and hand-written expressions.
                originalSource=value;
                value=member.getOrDefault("stringValue",value);
                originalText=value;
            }
        }

        String initializer() {
            if(!isString())return value;
            if(value.equals(originalText))return originalSource;
            if(value.isEmpty())return "";
            String escaped=value.replace("\\","\\\\").replace("\"","\\\"")
                    .replace("\n","\\n").replace("\r","\\r").replace("\t","\\t")
                    .replace("\b","\\b").replace("\f","\\f");
            return "\""+escaped+"\"";
        }

        boolean supports(Option option) {
            if(isStatic())return false;
            if(!isFinal())return true;
            if(option==SETTER)return false;
            return initializer().isEmpty()||option!=CONSTRUCTOR&&option!=BUILDER;
        }

        String declaration(boolean builder) {
            String access=builder?"private":visibility;
            String modifiers=(access+" ").replaceFirst("^package ","");
            String expression=initializer();
            String assignment=expression.isEmpty()?"":" = "+expression;
            return (builder?"":prefix)+modifiers+type+" "+name+assignment+";";
        }

        boolean isBoolean() {
            return type.equals("boolean")||type.equals("Boolean")||type.equals("java.lang.Boolean");
        }

        String property() {
            if(isBoolean()&&name.startsWith("is")&&name.length()>2&&Character.isUpperCase(name.charAt(2)))
                return name.substring(2);
            if(name.length()>1&&Character.isUpperCase(name.charAt(1)))return name;
            return Character.toUpperCase(name.charAt(0))+name.substring(1);
        }

        String getter() { return (isBoolean()?"is":"get")+property(); }
        String setter() { return "set"+property(); }
        String setterKey() { return setter()+"("+type+")"; }

        String defaultValue() {
            String expression=initializer();
            if(!expression.isEmpty()) {
                if(expression.startsWith("{")&&type.endsWith("]"))return "new "+type+expression;
                return expression;
            }
            switch(type) {
                case "boolean":return "false";
                case "byte":case "short":case "char":return "("+type+") 0";
                case "int":case "long":case "float":case "double":return "0";
                default:return "null";
            }
        }
    }

    private static final Pattern TYPE_NAME=Pattern.compile("[\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}.]*");
    private static final Pattern TYPE_CHARS=Pattern.compile("[\\p{javaJavaIdentifierPart}.<>,? \\[\\]]+");
    private static final Set<String> INVALID_TYPES=Set.of("var","void","static","final","transient","volatile","public","protected","private");
    private static final List<String> IMPORT_PACKAGES=List.of("java.math","java.time","java.sql","java.io","java.net",
            "java.nio.file","java.util.concurrent","java.util.function","java.util.stream","java.util.regex");
    String name="",path="Class/Bean/",builderName="",builderPath="Class/Builder/";
    final List<Field> fields=new ArrayList<>();
    final Set<Option> enabled=EnumSet.noneOf(Option.class);
    private final Map<String,String> typeImports=new LinkedHashMap<>();
    BeanClassEdit edit;

    void validate() {
        if(!CustomJavaTypes.validName(name))throw new IllegalArgumentException("请填写有效的 Java 类名称。");
        if(enabled.contains(BUILDER)&&(!CustomJavaTypes.validName(builderName)||builderName.equals(name)))
            throw new IllegalArgumentException("Builder 名称必须是有效的 Java 类名，且与 Bean 不同。");
        Set<String> names=new HashSet<>();
        for(Field field:fields) {
            if(!JavaEditing.validIdentifier(field.name))throw new IllegalArgumentException("属性名无效："+field.name);
            if(!names.add(field.name))throw new IllegalArgumentException("属性名重复："+field.name);
            field.visibility=Field.visibilityLabel(field.visibility);
            if(!Field.VISIBILITIES.contains(field.visibility))
                throw new IllegalArgumentException("可见性无效："+field.name+"，请从下拉列表选择访问修饰符。");
            if(field.isFinal()&&field.initializer().isEmpty()&&!includes(field,CONSTRUCTOR)
                    &&(field.isStatic()||edit==null||!edit.hasCustomConstructor()))
                throw new IllegalArgumentException("请为 final 属性 "+field.name+" 填写数值或通过构造方法赋值。");
            if(!validType(field.type))
                throw new IllegalArgumentException("请填写有效的属性类型："+field.name);
        }
    }

    void checkInitializers()throws Throwable {
        List<Field> initialized=fields.stream().filter(field->!field.initializer().isEmpty()).collect(Collectors.toList());
        if(initialized.isEmpty())return;
        // Check expression boundaries with javac, including commas in calls and array initializers.
        StringBuilder sample=new StringBuilder("class InitialValues {\n");
        for(Field field:initialized)sample.append(field.declaration(false)).append('\n');
        List<Map<String,String>> parsed=CustomJavaModel.members(sample.append('}').toString(),"beanMembers");
        for(int i=0;i<initialized.size();i++) {
            Field field=initialized.get(i);
            if(i+1>=parsed.size()||!field.initializer().equals(parsed.get(i+1).get("value")))
                throw new IllegalArgumentException("请为属性 "+field.name+" 填写单个 Java 初始值，省略末尾分号。");
        }
    }

    // Keep a single field per row. Javac checks the complete generic/array syntax before insertion.
    private static boolean validType(String type) {
        if(type.isBlank()||!TYPE_CHARS.matcher(type).matches())return false;
        Matcher tokens=TYPE_NAME.matcher(type);
        while(tokens.find())if(INVALID_TYPES.contains(tokens.group()))return false;
        int depth=0;
        for(int i=0;i<type.length();i++) {
            char token=type.charAt(i);
            if(token=='<')depth++;
            if(token=='>')depth--;
            if(depth<0||token==','&&depth==0)return false;
        }
        return depth==0;
    }

    static void normalizeNativeStringFields(Map<String,List<Map<String,String>>> parts) {
        for(Map<String,String> field:parts.getOrDefault("fields",List.of())) {
            if(!"java.lang.String".equals(field.get("type")))continue;
            String contents=stringContents(field.get("value"));
            if(contents==null||contents.isEmpty())continue;
            field.put("type","String");
            field.put("value",contents);
        }
    }

    private static String stringContents(String expression) {
        if(expression==null||expression.length()<2||expression.charAt(0)!='"')return null;
        for(int i=1;i<expression.length();i++) {
            char character=expression.charAt(i);
            if(character=='\\')i++;
            else if(character=='"')return i==expression.length()-1?expression.substring(1,i):null;
        }
        return null;
    }

    private boolean includes(Field field,Option option) {
        if(option==BUILDER&&edit!=null&&!enabled.contains(BUILDER))return field.supports(option)&&edit.usedByFactory(field);
        return field.supports(option)&&enabled.contains(option)&&field.selected.contains(option);
    }

    private List<Field> selected(Option option) {
        return fields.stream().filter(field->includes(field,option)).collect(Collectors.toList());
    }

    private static String parameters(List<Field> fields) {
        return fields.stream().map(field->field.type+" "+field.name).collect(Collectors.joining(", "));
    }

    void normalizeTypes(ClassLoader loader)throws Throwable {
        String context=CustomJavaModel.template(loader,name,"Class");
        if(edit!=null)context=edit.importContext()+"\n"+context;
        for(String entry:JavaUnitImports.names(context)) {
            if(!entry.startsWith("static ")&&!entry.endsWith(".*"))
                typeImports.putIfAbsent(entry.substring(entry.lastIndexOf('.')+1),entry);
        }
        // Reserve names already used in other rows before adding imports for qualified types.
        Map<String,String> bindings=new HashMap<>(typeImports);
        for(Field field:fields) {
            Matcher tokens=TYPE_NAME.matcher(field.type);
            while(tokens.find()) {
                String token=tokens.group();
                if(!token.contains("."))bindings.putIfAbsent(token,qualifiedType(token));
            }
        }
        for(Field field:fields) {
            Matcher tokens=TYPE_NAME.matcher(field.type);
            StringBuffer shortened=new StringBuffer();
            while(tokens.find()) {
                String token=tokens.group();
                if(!token.contains("."))continue;
                String simple=token.substring(token.lastIndexOf('.')+1);
                if(!Character.isUpperCase(simple.charAt(0))||simple.equals(name))continue;
                String bound=bindings.get(simple);
                if(bound!=null&&!bound.equals(token))continue;
                if(!JavaUnitImports.reference(context,token,loader).equals(simple))continue;
                bindings.put(simple,token);
                typeImports.put(simple,token);
                tokens.appendReplacement(shortened,Matcher.quoteReplacement(simple));
            }
            tokens.appendTail(shortened);
            field.type=shortened.toString();
        }
    }

    private String qualifiedType(String token) {
        if(token.contains("."))return token;
        if(typeImports.containsKey(token))return typeImports.get(token);
        if(available("java.lang."+token))return "java.lang."+token;
        if(available("java.util."+token))return "java.util."+token;
        if(edit!=null)for(String entry:JavaUnitImports.names(edit.importContext())) {
            if(!entry.startsWith("static ")&&entry.endsWith(".*")&&available(entry.substring(0,entry.length()-1)+token))
                return entry.substring(0,entry.length()-1)+token;
        }
        for(String pkg:IMPORT_PACKAGES)if(available(pkg+"."+token))return pkg+"."+token;
        return token;
    }

    String typeKey(String type) {
        Matcher tokens=TYPE_NAME.matcher(type);
        StringBuffer qualified=new StringBuffer();
        while(tokens.find())tokens.appendReplacement(qualified,Matcher.quoteReplacement(qualifiedType(tokens.group())));
        return tokens.appendTail(qualified).toString().replaceAll("\\s+","");
    }

    String methodKey(String key) {
        int args=key.indexOf('(');
        return key.substring(0,args)+typeKey(key.substring(args));
    }

    private String header(ClassLoader loader,String name,List<Field> fields,boolean builder)throws Throwable {
        String template=CustomJavaModel.template(loader,name,"Class");
        String prefix=template.substring(0,template.indexOf("public class "+name));
        List<String> imports=JavaUnitImports.names(prefix);
        Set<String> additions=new TreeSet<>();
        Set<String> checked=new HashSet<>();
        for(Field field:fields) {
            Matcher tokens=TYPE_NAME.matcher(field.type);
            while(tokens.find()) {
                String token=tokens.group();
                if(token.contains(".")||token.equals(name)||!Character.isUpperCase(token.charAt(0))||!checked.add(token))continue;
                if(imports.stream().anyMatch(entry->entry.endsWith("."+token)))continue;
                if(typeImports.containsKey(token)) {
                    String qualified=typeImports.get(token);
                    if(!qualified.startsWith("java.lang."))additions.add(qualified);
                    continue;
                }
                if(available("java.lang."+token)||available("java.util."+token))continue;
                for(String pkg:IMPORT_PACKAGES) {
                    if(available(pkg+"."+token)) {additions.add(pkg+"."+token);break;}
                }
            }
        }
        StringBuilder code=new StringBuilder(prefix.stripTrailing()).append('\n');
        for(String addition:additions)code.append("import ").append(addition).append(";\n");
        code.append("\npublic class ").append(name).append(" {\n");
        for(Field field:fields)code.append("  ").append(field.declaration(builder)).append('\n');
        return code.toString();
    }

    private static boolean available(String name) {
        try {
            Class<?> type=Class.forName(name,false,ClassLoader.getPlatformClassLoader());
            return java.lang.reflect.Modifier.isPublic(type.getModifiers());
        }catch(ClassNotFoundException absent){return false;}
    }

    String beanSource(ClassLoader loader)throws Throwable {
        normalizeTypes(loader);
        StringBuilder code=new StringBuilder(header(loader,name,fields,false));
        List<Field> constructor=selected(CONSTRUCTOR);
        if(edit==null||enabled.contains(CONSTRUCTOR)||edit.generateDefaultConstructor()) {
            code.append("\n  public ").append(name).append('(').append(parameters(constructor)).append(") {\n");
            for(Field field:constructor)code.append("    this.").append(field.name).append(" = ").append(field.name).append(";\n");
            code.append("  }\n");
        }
        Set<String> methods=new HashSet<>(Set.of("getClass"));
        for(Field field:fields) {
            if(includes(field,GETTER)) {
                String getter=field.getter();
                checkMethod(methods,getter);
                code.append("\n  public ").append(field.type).append(' ').append(getter).append("() {\n")
                        .append("    return this.").append(field.name).append(";\n  }\n");
            }
            if(includes(field,SETTER)) {
                String setter=field.setter();
                checkMethod(methods,setter);
                code.append("\n  public void ").append(setter).append('(').append(field.type).append(' ').append(field.name)
                        .append(") {\n    this.").append(field.name).append(" = ").append(field.name).append(";\n  }\n");
            }
        }
        if(enabled.contains(EQUALITY))appendEquality(code);
        if(enabled.contains(STRING))appendToString(code);
        List<Field> builder=selected(BUILDER);
        if(!constructor.containsAll(builder))appendFactory(code,constructor,builder);
        return code.append("}\n").toString();
    }

    private static void checkMethod(Set<String> methods,String method) {
        if(!methods.add(method))throw new IllegalArgumentException("访问方法重名："+method+"，请调整属性名或勾选范围。");
    }

    private String reference(String simple,String pkg) {
        if(name.equals(simple)||fields.stream().anyMatch(field->field.name.equals(simple)))return pkg+"."+simple;
        return simple;
    }

    private static String unique(String base,Set<String> used) {
        String candidate=base;
        for(int i=1;!JavaEditing.validIdentifier(candidate)||!used.add(candidate);i++)candidate=base+i;
        return candidate;
    }

    private String arrayValue(Field field,String method) {
        if(!field.type.endsWith("]"))return field.name;
        String array=field.type.replace(" ","");
        if(array.endsWith("[][]")||array.equals("Object[]")||array.equals("java.lang.Object[]"))
            method="deep"+Character.toUpperCase(method.charAt(0))+method.substring(1);
        return reference("Arrays","java.util")+"."+method+"("+field.name+")";
    }

    private void appendEquality(StringBuilder code) {
        List<Field> chosen=selected(EQUALITY);
        Set<String> used=fields.stream().map(field->field.name).collect(Collectors.toSet());
        String argument=unique("o",used);
        String other=unique(Character.toLowerCase(name.charAt(0))+name.substring(1),used);
        String objects=reference("Objects","java.util");
        code.append("\n  public boolean equals(").append(reference("Object","java.lang")).append(' ').append(argument).append(") {\n")
                .append("    if (").append(argument).append(" == null || getClass() != ").append(argument).append(".getClass()) return false;\n");
        if(!chosen.isEmpty())code.append("    ").append(name).append(' ').append(other).append(" = (").append(name).append(") ").append(argument).append(";\n");
        StringJoiner checks=new StringJoiner(" && ");
        StringJoiner values=new StringJoiner(", ");
        for(Field field:chosen) {
            String comparison=field.type.endsWith("]")?"deepEquals":"equals";
            checks.add(objects+"."+comparison+"("+field.name+", "+other+"."+field.name+")");
            values.add(arrayValue(field,"hashCode"));
        }
        code.append("    return ").append(chosen.isEmpty()?"true":checks.toString()).append(";\n  }\n")
                .append("\n  public int hashCode() {\n    return ").append(objects).append(".hash(").append(values).append(");\n  }\n");
    }

    private void appendToString(StringBuilder code) {
        List<Field> chosen=selected(STRING);
        code.append("\n  public ").append(reference("String","java.lang")).append(" toString() {\n    return \"").append(name).append("{");
        if(chosen.isEmpty()) {
            code.append("}\";\n  }\n");
            return;
        }
        code.append("\" +\n");
        String separator="";
        for(Field field:chosen) {
            boolean quoted=field.isString();
            code.append("            \"").append(separator).append(field.name).append(quoted?"='\" + ":"=\" + ");
            code.append(arrayValue(field,"toString"));
            if(quoted)code.append(" + '\\''");
            code.append(" +\n");
            separator=", ";
        }
        code.append("            '}';\n  }\n");
    }

    private String construct(List<Field> constructor,String prefix) {
        StringJoiner args=new StringJoiner(", ");
        for(Field field:constructor)args.add(includes(field,BUILDER)?prefix+field.name:field.defaultValue());
        return "new "+name+"("+args+")";
    }

    // Extra Builder fields must be assigned inside the Bean, even with all setters disabled.
    private void appendFactory(StringBuilder code,List<Field> constructor,List<Field> builder) {
        Set<String> names=builder.stream().map(field->field.name).collect(Collectors.toSet());
        String local="bean";
        while(names.contains(local))local+="_";
        code.append("\n  static ").append(name).append(" fromBuilder(").append(parameters(builder)).append(") {\n")
                .append("    ").append(name).append(' ').append(local).append(" = ").append(construct(constructor,"")).append(";\n");
        for(Field field:builder)if(!constructor.contains(field))
            code.append("    ").append(local).append('.').append(field.name).append(" = ").append(field.name).append(";\n");
        code.append("    return ").append(local).append(";\n  }\n");
    }

    String builderSource(ClassLoader loader)throws Throwable {
        normalizeTypes(loader);
        List<Field> builder=selected(BUILDER),constructor=selected(CONSTRUCTOR);
        StringBuilder code=new StringBuilder(header(loader,builderName,builder,true));
        code.append("\n  public static ").append(builderName).append(" builder() {\n    return new ").append(builderName).append("();\n  }\n");
        for(Field field:builder) {
            code.append("\n  public ").append(builderName).append(' ').append(field.name).append('(').append(field.type)
                    .append(' ').append(field.name).append(") {\n    this.").append(field.name).append(" = ").append(field.name)
                    .append(";\n    return this;\n  }\n");
        }
        String expression=construct(constructor,"this.");
        if(!constructor.containsAll(builder)) {
            String args=builder.stream().map(field->"this."+field.name).collect(Collectors.joining(", "));
            expression=name+".fromBuilder("+args+")";
        }
        return code.append("\n  public ").append(name).append(" build() {\n    return ").append(expression).append(";\n  }\n}\n").toString();
    }
}
