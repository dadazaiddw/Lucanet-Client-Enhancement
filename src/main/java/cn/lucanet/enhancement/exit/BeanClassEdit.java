package cn.lucanet.enhancement.exit;

import java.util.*;
import java.util.stream.Collectors;
import cn.lucanet.enhancement.exit.BeanDefinition.Field;
import cn.lucanet.enhancement.exit.BeanDefinition.Option;

import static cn.lucanet.enhancement.exit.BeanDefinition.Option.*;
import static cn.lucanet.enhancement.exit.CustomJavaModel.*;

/** Edits original source ranges. Only methods matching the generator are managed by the checkboxes. */
final class BeanClassEdit {
    private final Object node,parent;
    private CustomJavaModel.Version baseline;
    // The merge ranges always refer to the opening source, even after Ctrl+S.
    private final String source;
    private final boolean nativeStructure,requiresNative;
    private final List<Map<String,String>> members;
    private final Map<Field,Map<String,String>> originalFields=new LinkedHashMap<>();
    private final Set<String> managed=new HashSet<>();
    private boolean customConstructor,defaultConstructor;
    private String factoryKey;
    private final Set<Field> factoryFields=new LinkedHashSet<>();

    BeanClassEdit(Object node)throws Throwable {
        this.node=node;
        parent=call(node,"getParent");
        baseline=version(node);
        baseline.checkReadback();
        if(!baseline.editableAsSource())throw new IllegalArgumentException("该类包含额外原生部件，请在原生结构中编辑。");
        source=baseline.source();
        Map<String,String> data=attributes(node).getOrDefault(ATTRIBUTE,Map.of());
        nativeStructure=!baseline.hasStoredSource()||useNativeStructure(data);
        requiresNative=!baseline.hasStoredSource()||hasNativeParts(node);
        members=members(source,"beanMembers");
    }

    boolean nativeStructure() { return nativeStructure; }
    boolean requiresNative() { return requiresNative; }
    boolean hasCustomConstructor() { return customConstructor; }
    boolean generateDefaultConstructor() { return defaultConstructor&&!customConstructor; }
    String importContext() { return source; }

    void load(BeanDefinition bean)throws Throwable {
        bean.edit=this;
        bean.name=members.get(0).get("name");
        for(Map<String,String> member:members)if("field".equals(member.get("kind"))) {
            Field field=new Field(member.get("name"),member.get("type"));
            field.visibility=member.get("visibility");
            field.loadValue(member);
            field.prefix=member.get("prefix");
            field.selected.clear();
            bean.fields.add(field);
            originalFields.put(field,member);
        }
        bean.normalizeTypes(node.getClass().getClassLoader());
        Map<String,Map<String,String>> methods=methods(bean,members);
        Map<String,Option> candidates=new HashMap<>();
        for(Map<String,String> method:methods.values()) {
            String key=bean.methodKey(method.get("key"));
            if(key.startsWith("fromBuilder(")&&factoryKey==null) {
                factoryKey=key;
                candidates.put(key,BUILDER);
                List<String> args=Arrays.asList(method.get("args").split(","));
                for(Field field:bean.fields)if(args.contains(field.name)) {
                    field.selected.add(BUILDER);
                    factoryFields.add(field);
                }
            }
            if(key.startsWith("<init>(")) {
                List<Field> fields=constructorFields(bean,method);
                if(fields==null||candidates.containsValue(CONSTRUCTOR))continue;
                candidates.put(key,CONSTRUCTOR);
                for(Field field:fields)field.selected.add(CONSTRUCTOR);
            }
        }
        String equalityKey=bean.methodKey("equals(Object)");
        String equals=methods.getOrDefault(equalityKey,Map.of()).getOrDefault("normalized","");
        String display=methods.getOrDefault("toString()",Map.of()).getOrDefault("normalized","");
        for(Field field:bean.fields) {
            String getter=field.getter()+"()";
            if(methods.containsKey(getter)) {
                candidates.put(getter,GETTER);
                field.selected.add(GETTER);
            }
            String setter=bean.methodKey(field.setterKey());
            if(methods.containsKey(setter)) {
                candidates.put(setter,SETTER);
                field.selected.add(SETTER);
            }
            if(equals.contains(".equals("+field.name+",")||equals.contains(".deepEquals("+field.name+","))field.selected.add(EQUALITY);
            if(display.contains("{"+field.name+"=")||display.contains("\""+field.name+"=")||display.contains(","+field.name+"="))field.selected.add(STRING);
        }
        if(methods.containsKey(equalityKey)&&methods.containsKey("hashCode()")) {
            candidates.put(equalityKey,EQUALITY);
            candidates.put("hashCode()",EQUALITY);
        }
        if(methods.containsKey("toString()"))candidates.put("toString()",STRING);
        bean.enabled.addAll(candidates.values());
        // Compare parsed syntax, including the declaration and implementation, before replacing anything.
        selectGeneratedMethods(bean,methods,candidates);
    }

    private void selectGeneratedMethods(BeanDefinition bean,Map<String,Map<String,String>> methods,
            Map<String,Option> candidates)throws Throwable {
        String expected=bean.beanSource(node.getClass().getClassLoader());
        Map<String,Map<String,String>> generated=methods(bean,members(expected,"beanMembers"));
        for(String key:candidates.keySet()) {
            Map<String,String> actual=methods.get(key),template=generated.get(key);
            String text=slice(source,actual);
            if(template!=null&&equivalent(bean,actual,template,candidates.get(key))&&!text.contains("//")&&!text.contains("/*"))
                managed.add(key);
        }
        String equalityKey=bean.methodKey("equals(Object)");
        if(!managed.contains(equalityKey)||!managed.contains("hashCode()")) {
            managed.remove(equalityKey);
            managed.remove("hashCode()");
        }
        bean.enabled.clear();
        for(String key:managed)bean.enabled.add(candidates.get(key));
        // An existing factory belongs to the Bean. Recreating a separate Builder is opt-in.
        bean.enabled.remove(BUILDER);
        for(String key:methods.keySet())if(key.startsWith("<init>(")) {
            if(managed.contains(key))defaultConstructor=true;
            else customConstructor=true;
        }
        for(Field field:bean.fields) {
            if(!managed.contains(field.getter()+"()"))field.selected.remove(GETTER);
            if(!managed.contains(bean.methodKey(field.setterKey())))field.selected.remove(SETTER);
            for(Option option:Option.values()) {
                if(option==BUILDER&&managed.contains(factoryKey))continue;
                if(!bean.enabled.contains(option))field.selected.add(option);
            }
        }
    }

    private static List<Field> constructorFields(BeanDefinition bean,Map<String,String> method) {
        List<String> args=method.get("args").isEmpty()?List.of():Arrays.asList(method.get("args").split(","));
        String body=method.get("normalized");
        if(!body.startsWith("{")||!body.endsWith("}"))return null;
        String[] statements=body.substring(1,body.length()-1).split(";",-1);
        if(statements.length!=args.size()+1||!statements[args.size()].isEmpty())return null;
        List<Field> fields=new ArrayList<>();
        int previous=-1;
        for(int i=0;i<args.size();i++) {
            String statement=statements[i];
            Field matched=null;
            for(Field field:bean.fields) {
                String assignment=field.name+"="+args.get(i);
                if(statement.equals("this."+assignment)||!field.name.equals(args.get(i))&&statement.equals(assignment))matched=field;
            }
            if(matched==null||!matched.supports(CONSTRUCTOR)||bean.fields.indexOf(matched)<=previous)return null;
            previous=bean.fields.indexOf(matched);
            fields.add(matched);
        }
        String parameters=fields.stream().map(field->field.type).collect(Collectors.joining(","));
        return bean.methodKey("<init>("+parameters+")").equals(bean.methodKey(method.get("key")))?fields:null;
    }

    private static boolean equivalent(BeanDefinition bean,Map<String,String> actual,Map<String,String> template,Option option) {
        if(actual.get("syntax").equals(template.get("syntax")))return true;
        if(!"true".equals(actual.get("plainPublic"))
                ||!bean.typeKey(actual.getOrDefault("returnType","")).equals(bean.typeKey(template.getOrDefault("returnType",""))))return false;
        if(option==CONSTRUCTOR)return constructorFields(bean,actual)!=null;
        if(option==GETTER||option==SETTER)for(Field field:bean.fields) {
            if(!field.supports(option))continue;
            String key=bean.methodKey(actual.get("key")),body=actual.get("normalized");
            if(option==GETTER&&key.equals(field.getter()+"()"))
                return bean.typeKey(field.type).equals(bean.typeKey(actual.get("returnType")))
                        &&(body.equals("{returnthis."+field.name+";}")||body.equals("{return"+field.name+";}"));
            if(option==SETTER&&key.equals(bean.methodKey(field.setterKey()))) {
                String argument=actual.get("args"),assignment=field.name+"="+argument+";";
                return body.equals("{this."+assignment+"}")||!argument.equals(field.name)&&body.equals("{"+assignment+"}");
            }
        }
        return actual.get("args").equals(template.get("args"))&&actual.get("body").equals(template.get("body"));
    }

    private static Map<String,Map<String,String>> methods(BeanDefinition bean,List<Map<String,String>> members) {
        Map<String,Map<String,String>> result=new LinkedHashMap<>();
        for(Map<String,String> member:members)if("method".equals(member.get("kind")))result.put(bean.methodKey(member.get("key")),member);
        return result;
    }

    boolean usedByFactory(Field field) {
        return managed.contains(factoryKey)&&factoryFields.contains(field);
    }

    String merge(BeanDefinition bean,String generated)throws Throwable {
        List<Map<String,String>> draft=members(generated,"beanMembers");
        Map<String,Map<String,String>> additions=methods(bean,draft);
        List<Change> changes=new ArrayList<>();
        StringBuilder extra=new StringBuilder();
        Map<Integer,List<Field>> groups=new LinkedHashMap<>();
        for(Field field:originalFields.keySet()) {
            int start=Integer.parseInt(originalFields.get(field).get("start"));
            groups.computeIfAbsent(start,ignored->new ArrayList<>()).add(field);
        }
        for(List<Field> group:groups.values()) {
            boolean changed=false;
            for(Field field:group) {
                Map<String,String> old=originalFields.get(field);
                if(!bean.fields.contains(field)||!field.type.equals(old.get("type"))||!field.name.equals(old.get("name"))
                        ||!field.visibility.equals(old.get("visibility"))||!field.initializer().equals(old.getOrDefault("value","")))changed=true;
            }
            if(changed) {
                String replacement=group.stream().filter(bean.fields::contains).map(f->f.declaration(false)).collect(Collectors.joining("\n  "));
                changes.add(new Change(originalFields.get(group.get(0)),originalFields.get(group.get(group.size()-1)),replacement));
            }
        }
        for(Field field:bean.fields)if(!originalFields.containsKey(field))extra.append("  ").append(field.declaration(false)).append('\n');
        for(Map.Entry<String,Map<String,String>> entry:methods(bean,members).entrySet()) {
            String key=entry.getKey();
            Map<String,String> method=entry.getValue();
            if(!managed.contains(key)) {
                if(additions.containsKey(key))throw new IllegalArgumentException("已保留自定义方法 "+key+"，请取消对应生成项。");
                continue;
            }
            Map<String,String> replacement=additions.remove(key);
            if(replacement!=null&&replacement.get("syntax").equals(method.get("syntax")))continue;
            changes.add(new Change(method,method,replacement==null?"":slice(generated,replacement)));
        }
        for(Map<String,String> method:additions.values())extra.append("\n  ").append(slice(generated,method)).append('\n');
        StringBuilder updated=new StringBuilder(source);
        if(extra.length()>0)updated.insert(Integer.parseInt(members.get(0).get("end")),"\n"+extra);
        changes.sort(Comparator.comparingInt((Change change)->change.start).reversed());
        for(Change change:changes)updated.replace(change.start,change.end,change.text);
        List<String> imports=JavaUnitImports.names(source);
        Set<String> defaults=new HashSet<>(JavaUnitImports.names(template(node.getClass().getClassLoader(),bean.name,"Class")));
        StringBuilder addedImports=new StringBuilder();
        for(String entry:JavaUnitImports.names(generated)) {
            if(defaults.contains(entry)||imports.contains(entry))continue;
            String simple=entry.substring(entry.lastIndexOf('.'));
            if(imports.stream().noneMatch(name->name.endsWith(simple)))addedImports.append("import ").append(entry).append(";\n");
        }
        return updated.insert(Integer.parseInt(members.get(0).get("start")),addedImports).toString();
    }

    private static String slice(String text,Map<String,String> member) {
        return text.substring(Integer.parseInt(member.get("start")),Integer.parseInt(member.get("end")));
    }

    void save(Object context,String updated,Map<String,String> descriptor,Map<String,List<Map<String,String>>> parts)throws Throwable {
        if(parent!=call(node,"getParent")||!baseline.sameAs(version(node)))
            throw new IllegalArgumentException("Class 已发生变化，请重新打开修改窗口。");
        if(!baseline.source().equals(updated)||!baseline.matchesProjection(parts)) {
            CustomJavaModel.save(node,parent,context,updated,descriptor,parts,requiresNative);
            baseline=version(node);
        }
    }

    private static final class Change {
        final int start,end;
        final String text;
        Change(Map<String,String> first,Map<String,String> last,String text) {
            start=Integer.parseInt(first.get("start"));
            end=Integer.parseInt(last.get("end"));
            this.text=text;
        }
    }
}
