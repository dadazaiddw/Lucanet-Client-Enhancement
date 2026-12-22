package cn.lucanet.enhancement.exit;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.*;
import java.util.regex.Pattern;
import javax.swing.text.JTextComponent;

import static cn.lucanet.enhancement.exit.CustomJavaModel.create;
import static cn.lucanet.enhancement.exit.CustomJavaParts.constant;
import static cn.lucanet.enhancement.exit.JavaEditorContext.*;

/** Materialize a collection through the same script nodes and Java parts as the native editor. */
final class JavaCollectionEdit extends JavaNativeEdit {
    private static final String PROPERTIES="com.lucanet.common.dom.script.elements.properties.";
    private static final String CONTEXT_TYPE="com.lucanet.common.dom.script.api.ScriptExecutionContext";
    private static final Pattern INITIALIZED=Pattern.compile("\\bthis\\s*\\.\\s*context\\s*=(?!=)");
    private final JavaCollectionTemplate template;
    private final Object script,root,folder,variable,members,field;
    private final Object entry,contextField;
    private final String prefix,entryBefore,entryAfter;
    private final boolean newContext;
    private final boolean newField,newAccess;
    private boolean newFolder,newVariable;
    private Object access;
    private Object importFolder;
    private final Map<String,Object> imports=new LinkedHashMap<>();

    JavaCollectionEdit(JTextComponent text,JavaEditorContext context,String original,JavaCollectionTemplate template)throws Throwable {
        super(text,context,original,template.start,template.end,template.insert);
        this.template=template;
        if(template.name.equals("context"))throw new IllegalArgumentException("context 是蓝科脚本的执行上下文，请换一个集合名");
        Object owner=CustomJavaModel.field(context.code,"com.lucanet.common.dom.script.elements.ScriptElement");
        script=call(owner,"getScript");
        if(script==null||CustomJavaModel.isClass(owner))throw new IllegalStateException("请在有脚本变量的蓝科 Java 方法体中展开");
        root=call(script,"getVariableRootElement");
        members=partFolder(context.code,"MEMBER","MemberPart");
        if(root==null||members==null)throw new IllegalStateException("当前脚本没有可用的变量目录");

        Object existingFolder=findNode(root,template.kind,"VariableFolderElement");
        newFolder=existingFolder==null;
        folder=newFolder?node("VariableFolderElement",template.kind):existingFolder;
        Object existingVariable=findNode(folder,template.variable,template.kind+"Element");
        newVariable=existingVariable==null;
        variable=newVariable?node(template.kind+"Element",template.variable):existingVariable;

        Members current=new Members();
        current.scan(members);
        newField=template.addField&&current.local==null;
        newAccess=current.reference==null;
        access=current.reference;
        field=newField?privateField(template.type,template.name):current.local;
        if(template.addField&&!compatible())throw new IllegalStateException("字段 "+template.name+" 已存在，类型与 "+template.kind+" 不兼容");
        if(newAccess&&call(context.code,"getMethodPart","get"+template.variable)!=null)
            throw new IllegalStateException("当前类已有方法 get"+template.variable+"，无法生成同名变量引用");

        // Lucanet emits getX() against the field 'context', but a newly created
        // transformer/task only receives it as a parameter of init/execute.
        String method=owner.getClass().getName().endsWith(".JavaCodeTaskElement")?"execute":"init";
        entry=call(context.code,"getMethodPart",method);
        if(entry==null||!methodSignature(entry).matches("(?s).*\\bScriptExecutionContext\\s+context\\b.*"))
            throw new IllegalStateException("当前类没有接收蓝科执行上下文的 init 或 execute 方法");
        newContext=current.execution==null;
        contextField=newContext?privateField("ScriptExecutionContext","context"):current.execution;
        if(!Set.of("ScriptExecutionContext",CONTEXT_TYPE).contains(call(contextField,"getType")))
            throw new IllegalStateException("已有 context 字段的类型不是 ScriptExecutionContext");
        entryBefore=(String)call(entry,"getBody");
        String body=entry==context.part?original:Objects.toString(entryBefore,"");
        boolean initialized=INITIALIZED.matcher(JavaEditing.mask(body)).find()
                ||!Objects.toString(call(contextField,"getValue"),"").isBlank();
        int first=0;
        while(first<body.length()&&(body.charAt(first)==' '||body.charAt(first)=='\t'))first++;
        String indent=body.substring(0,first);
        String line=initialized?"":indent+"this.context = context;"+JavaEditing.separator(body,JavaEditing.lineEnd(body,0));
        prefix=entry==context.part?line:"";
        entryAfter=entry==context.part||initialized?entryBefore:(line+body).trim();
    }

    private Object privateField(String type,String name)throws Throwable {
        ClassLoader loader=context.code.getClass().getClassLoader();
        return create(loader,PACKAGE+"LocalMemberPart",constant(loader,"Part$Editability","EDITABLE"),
                constant(loader,"Part$Visibility","PRIVATE"),type,name,null);
    }

    @Override String prologue(){return prefix;}

    boolean needsTypeLookup(){
        return (newField||!template.addField)&&!template.typeNames.isEmpty();
    }

    void prepareImports(List<Map<String,String>> plan)throws Throwable {
        if(plan.isEmpty())return;
        importFolder=context.importFolder();
        if(importFolder==null)throw new IllegalStateException("当前类没有可用的导包目录");
        for(Map<String,String> row:plan){
            if(row.containsKey("problem"))throw new IllegalArgumentException(row.get("problem"));
            String qualified=row.get("import");
            imports.put(qualified,context.newImport(qualified));
        }
    }

    private Object node(String type,String name)throws Throwable {
        Object node=create(script.getClass().getClassLoader(),PROPERTIES+type);
        Map<String,String> labels=new LinkedHashMap<>();
        for(Object language:(List<?>)call(script,"getAvailableLanguages"))labels.put(String.valueOf(call(language,"getID")),name);
        Object selected=call(script,"getSelectedLanguage");
        if(selected!=null)labels.put(String.valueOf(call(selected,"getID")),name);
        call(node,"setAttributeMap",null,Map.of("label",labels));
        call(node,"setIdentifier",null,name);
        return node;
    }

    private static Object findNode(Object parent,String name,String type)throws Throwable {
        Object match=null;
        for(Object child:children(parent)){
            if(!name.equals(child.toString()))continue;
            if(match!=null||!child.getClass().getName().equals(PROPERTIES+type))
                throw new IllegalStateException("变量目录中存在同名或类型不匹配的节点 "+name);
            match=child;
        }
        return match;
    }

    private final class Members {
        Object local,reference,execution;
        void scan(Object folder)throws Throwable {
            for(Object part:children(folder)){
                String type=part.getClass().getName();
                if(isFolder(part.getClass()))scan(part);
                else if(type.equals(PACKAGE+"GlobalMemberAccessPart")){
                    Object target=CustomJavaModel.field(part,PROPERTIES+"JavaVariableSource");
                    if(target==variable){
                        if(reference!=null)throw new IllegalStateException("当前类已有重复变量引用 "+template.variable);
                        reference=part;
                    }else if(template.variable.equals(String.valueOf(target))){
                        throw new IllegalStateException("当前类已引用其他同名变量 "+template.variable);
                    }
                }else if(type.equals(PACKAGE+"LocalMemberPart")&&"context".equals(call(part,"getName"))){
                    execution=part;
                }else if(template.name.equals(call(part,"getName"))){
                    if(!type.equals(PACKAGE+"LocalMemberPart")){
                        if(template.addField)throw new IllegalStateException("当前类已有同名成员 "+template.name);
                        continue;
                    }
                    if(local!=null)
                        throw new IllegalStateException("当前类已有同名成员 "+template.name);
                    local=part;
                }
            }
        }
    }

    private boolean compatible()throws Throwable {
        if(!template.addField)return true;
        String type=String.valueOf(call(field,"getType")).trim();
        int generic=type.indexOf('<');
        String raw=generic<0?type:type.substring(0,generic).trim();
        return raw.equals(template.kind)||raw.equals("java.util."+template.kind);
    }

    @Override boolean modelMatches(boolean applied)throws Throwable {
        if(call(script,"getVariableRootElement")!=root||partFolder(context.code,"MEMBER","MemberPart")!=members)return false;
        if(!imports.isEmpty()){
            if(context.importFolder()!=importFolder)return false;
            List<Object> entries=new ArrayList<>();
            collectImports(importFolder,entries);
            for(Map.Entry<String,Object> added:imports.entrySet()){
                if(contains(importFolder,added.getValue())!=applied)return false;
                String suffix=added.getKey().substring(added.getKey().lastIndexOf('.'));
                for(Object part:entries){
                    String name=(String)call(part,"getName");
                    if(part==added.getValue()?!added.getKey().equals(name):name.endsWith(suffix))return false;
                }
            }
        }
        if(findNode(root,template.kind,"VariableFolderElement")!=(!applied&&newFolder?null:folder))return false;
        if(findNode(folder,template.variable,template.kind+"Element")!=(!applied&&newVariable?null:variable))return false;
        Members current=new Members();
        current.scan(members);
        if(current.execution!=(!applied&&newContext?null:contextField))return false;
        if(newContext&&(!"ScriptExecutionContext".equals(call(contextField,"getType"))||call(contextField,"getValue")!=null))return false;
        if(entry!=context.part&&!Objects.equals(entryBefore,entryAfter)
                &&!Objects.equals(call(entry,"getBody"),applied?entryAfter:entryBefore))return false;
        if(current.local!=(!applied&&newField?null:field)||current.reference!=(!applied&&newAccess?null:access))return false;
        if(newField&&(!template.type.equals(call(field,"getType"))||call(field,"getValue")!=null
                ||call(field,"getVisibility")!=constant(field.getClass().getClassLoader(),"Part$Visibility","PRIVATE")))return false;
        return compatible()&&(!newAccess||call(context.code,"getMethodPart","get"+template.variable)==null);
    }

    private static boolean contains(Object parent,Object part)throws Throwable {
        return children(parent).stream().anyMatch(child->child==part);
    }

    private void removePart(Object parent,Object part)throws Throwable {
        if(part==null||!contains(parent,part))return;
        try{call(parent,"removeChild",null,part);}
        catch(NoSuchMethodException legacy){
            // 2311 MemberPartFolder also declares a(MemberPart, MemberPart). A null
            // first argument cannot distinguish it from PartFolder's remove method.
            ClassLoader loader=parent.getClass().getClassLoader();
            Method remove=loader.loadClass(PACKAGE+"PartFolder").getDeclaredMethod("a",
                    loader.loadClass("com.lucanet.common.dom.base.DOMExecutionContext"),loader.loadClass(PACKAGE+"Part"));
            remove.setAccessible(true);
            MethodHandles.lookup().unreflect(remove).invoke(parent,null,part);
        }
        if(contains(parent,part))throw new IllegalStateException("无法移除集合成员或导包");
        if(part==access)call(call(context.context,"getDOMListenerManager"),"listenerKilled",part);
    }

    @Override void changeModel(boolean add)throws Throwable {
        if(add){
            if(newFolder&&call(folder,"getParent")==null)call(root,"addChild",context.context,folder);
            if(newVariable&&call(variable,"getParent")==null)call(folder,"addChild",context.context,variable);
            for(Object part:imports.values())if(!contains(importFolder,part))addImport(importFolder,part,null);
            if(newContext&&!contains(members,contextField))call(context.code,"addMemberPart",contextField,null);
            if(!Objects.equals(entryBefore,entryAfter))call(entry,"setBody",entryAfter,null);
            if(newField&&!contains(members,field))call(context.code,"addMemberPart",field,null);
            if(newAccess){
                if(access==null)access=create(context.code.getClass().getClassLoader(),PACKAGE+"GlobalMemberAccessPart",context.context,variable);
                if(!contains(members,access))call(context.code,"addMemberPart",access,null);
            }
        }else{
            if(newAccess)removePart(members,access);
            if(newField)removePart(members,field);
            if(!Objects.equals(entryBefore,entryAfter))call(entry,"setBody",entryBefore,null);
            if(newContext)removePart(members,contextField);
            for(Object part:imports.values())removePart(importFolder,part);
            // Another class may have started using this variable since expansion.
            if(newVariable&&call(variable,"getParent")==folder){
                Object manager=call(context.context,"getDOMListenerManager");
                Set<?> listeners=(Set<?>)call(manager,"getListenerForSubject",variable);
                if(listeners!=null&&!listeners.isEmpty())newVariable=false;
                else call(folder,"removeChild",context.context,variable);
            }
            if(newFolder&&call(folder,"getParent")==root){
                if(!children(folder).isEmpty())newFolder=false;
                else call(root,"removeChild",context.context,folder);
            }
        }
    }

    @Override void publish()throws Throwable {
        super.publish();
        // The explorer caches child rows separately from the Java editor's content.
        if(newFolder||newVariable){
            Object section=call(context.context,"getCurrentDOMSection");
            if(section!=null&&call(section,"getCurrentDOMRoot")==script)call(section,"structureChanged",true);
        }
    }

    @Override void verify()throws Throwable {
        String source=String.valueOf(call(context.code,"getSourceCode"));
        String getter="get"+template.variable;
        if(!Pattern.compile("\\bjava\\.util\\."+template.kind+"\\s+"+Pattern.quote(getter)+"\\s*\\(\\s*\\)").matcher(source).find())
            throw new IllegalStateException("蓝科未生成 "+getter+"()，请检查变量名和读取权限");
    }
}
