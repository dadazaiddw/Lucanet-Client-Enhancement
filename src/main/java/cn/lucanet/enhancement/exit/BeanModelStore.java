package cn.lucanet.enhancement.exit;

import java.util.*;

import static cn.lucanet.enhancement.exit.CustomJavaModel.*;

/** Keep detached originals alive until every replacement is attached on the native editor thread. */
final class BeanModelStore {
    private static final String ELEMENTS="com.lucanet.common.dom.script.elements.";
    private static final String CLASS_FOLDER=ELEMENTS+"classes.ClassFolderElement";
    private static final String DATA_FOLDER=ELEMENTS+"datamodel.DataModelFolderElement";
    private static final String MODEL=ELEMENTS+"datamodel.jdbc.JDBCDataModelElement";
    static final String TABLE=ELEMENTS+"datamodel.jdbc.JDBCDataModelTableElement";
    private final Object root,context;
    private final ClassLoader loader;
    private final Deque<Object> created=new ArrayDeque<>();

    interface Confirmation {
        boolean overwrite(List<String> targets)throws Throwable;
    }

    BeanModelStore(Object root,Object context) {
        this.root=root;
        this.context=context;
        loader=root.getClass().getClassLoader();
    }

    static boolean isModelFolder(Object node) {
        String type=node.getClass().getName();
        return type.equals(DATA_FOLDER)||type.equals(ELEMENTS+"datamodel.DataModelFolderRootElement");
    }

    static String label(Object node)throws Throwable {
        Object root=call(node,"getDOMRootNode");
        Object selected=call(root,"getSelectedLanguage");
        Map<String,String> labels=attributes(node).getOrDefault("label",Map.of());
        if(selected!=null) {
            String current=labels.get(String.valueOf(call(selected,"getID")));
            if(current!=null&&!current.isBlank())return current;
        }
        for(String label:labels.values())if(label!=null&&!label.isBlank())return label;
        return Objects.toString(call(node,"getIdentifier"),"");
    }

    private static void checkSegment(String value) {
        if(value.isBlank()||!value.equals(value.strip())||value.equals(".")||value.equals("..")
                ||value.matches(".*[/\\\\:*?\"<>|].*")||value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("名称或路径段无效："+value);
    }

    static List<String> path(String input,boolean model) {
        String value=input.strip().replace('\\','/');
        if(value.endsWith("/"))value=value.substring(0,value.length()-1);
        String[] segments=value.split("/",-1);
        String base=model?"数据模型":"Class";
        if(!base.equals(segments[0]))throw new IllegalArgumentException("路径必须位于 "+base+"/ 下。");
        if(model&&segments.length<2)throw new IllegalArgumentException("请在数据模型路径末尾填写关系型数据模型名称。");
        for(String segment:segments)checkSegment(segment);
        return Arrays.asList(segments).subList(1,segments.length);
    }

    void validateBean(BeanDefinition bean)throws Throwable {
        bean.validate();
        bean.checkInitializers();
        if(bean.edit==null)path(bean.path,false);
        if(bean.enabled.contains(BeanDefinition.Option.BUILDER))path(bean.builderPath,false);
    }

    void validateModel(ModelColumns model)throws Throwable {
        if(model.name.isBlank())throw new IllegalArgumentException("请输入表格名称。");
        if(!model.editing()) {
            checkSegment(model.name);
            path(model.path,true);
        }
        model.validate();
    }

    boolean save(BeanDefinition bean,ModelColumns model,Confirmation confirmation)throws Throwable {
        if(bean!=null)validateBean(bean);
        if(model!=null)validateModel(model);
        List<JavaClass> classes=new ArrayList<>();
        JavaClass revision=null;
        if(bean!=null) {
            String generated=bean.beanSource(loader);
            if(bean.edit!=null)generated=bean.edit.merge(bean,generated);
            JavaClass main=new JavaClass(bean.path,generated,bean.edit);
            if(bean.edit==null)classes.add(main);
            else revision=main;
            if(bean.enabled.contains(BeanDefinition.Option.BUILDER))
                classes.add(new JavaClass(bean.builderPath,bean.builderSource(loader),null));
        }
        Map<String,Object> originals=conflicts(classes,model);
        if(!originals.isEmpty()) {
            if(!confirmation.overwrite(List.copyOf(originals.keySet())))return false;
            // The modal confirmation runs a nested event loop. Never remove a different node.
            Map<String,Object> current=conflicts(classes,model);
            if(current.size()!=originals.size()||originals.entrySet().stream().anyMatch(e->current.get(e.getKey())!=e.getValue()))
                throw new IllegalArgumentException("目标已变化，请重新确认覆盖内容。");
        }
        Object table=null;
        if(model!=null&&!model.editing()) {
            table=namedNode(TABLE,model.name);
            model.writeTo(table);
        }
        Deque<Original> removed=new ArrayDeque<>();
        try {
            for(Object node:originals.values()) {
                Original old=new Original(node);
                removed.push(old);
                call(old.parent,"removeChild",context,node);
                // Removing a Class from the tree alone leaves its helper in the compiler registry.
                if(isClass(node))call(call(root,"getClasses"),"removeClass",node);
            }
            if(table!=null) {
                Object parent=resolve(model.path,true,true);
                requireFree(parent,model.name);
                attach(parent,table);
            }
            for(JavaClass entry:classes) {
                Object parent=resolve(entry.path,false,true);
                requireFree(parent,entry.descriptor.get("name"));
                Object node=CustomJavaModel.save(null,parent,context,entry.source,entry.descriptor,entry.parts);
                created.push(node);
                if(!hasNativeParts(node))throw new IllegalStateException(version(node).status().message);
            }
            if(!classes.isEmpty())call(call(root,"getClasses"),"javaContentChanged");
            // Only one side is edited in place. Apply it last, after all linked creations succeed.
            if(revision!=null)bean.edit.save(context,revision.source,revision.descriptor,revision.parts);
            if(model!=null&&model.editing())model.update(context);
        }catch(Throwable failure) {
            while(!created.isEmpty()) {
                Object node=created.pop();
                try {
                    if(call(node,"getParent")!=null)call(node,"kill",context);
                }catch(Throwable rollback){failure.addSuppressed(rollback);}
            }
            for(Original old:removed)try {
                if(call(old.node,"getParent")==null)call(old.parent,"addChild",context,old.node,old.index);
            }catch(Throwable rollback){failure.addSuppressed(rollback);}
            throw failure;
        }
        created.clear();
        // kill destroys child nodes and listeners, so only do it once rollback is no longer needed.
        for(Original old:removed)try {
            call(old.node,"kill",context);
        }catch(Throwable cleanup){EnhancementLog.error("BEAN_MODEL_CLEANUP_FAILED",cleanup);}
        return true;
    }

    private static final class Original {
        final Object node,parent;
        final int index;

        Original(Object node)throws Throwable {
            this.node=node;
            parent=call(node,"getParent");
            index=((List<?>)call(parent,"getChildren")).indexOf(node);
        }
    }

    Map<String,Object> scriptClasses()throws Throwable {
        Map<String,Object> classes=new LinkedHashMap<>();
        Iterator<?> nodes=(Iterator<?>)call(call(root,"getClassRoot"),"getTreeIterator");
        while(nodes.hasNext()) {
            Object node=nodes.next();
            if(isClass(node))classes.put((String)call(node,"getJavaClassName"),node);
        }
        return classes;
    }

    private Map<String,Object> conflicts(List<JavaClass> classes,ModelColumns model)throws Throwable {
        Map<String,Object> targets=new LinkedHashMap<>();
        Map<String,Object> existing=classes.isEmpty()?Map.of():scriptClasses();
        for(JavaClass entry:classes) {
            String name=entry.descriptor.get("name");
            Object parent=resolve(entry.path,false,false);
            Object old=existing.get(name);
            if(parent!=null) {
                Object atPath=find(parent,name);
                if(atPath!=null&&atPath!=old)throw new IllegalArgumentException("目标位置已有其他节点："+name);
            }
            if(old==null)continue;
            String kind=attributes(old).getOrDefault(ATTRIBUTE,Map.of()).getOrDefault("kind","CLASS");
            if(!kind.equals("CLASS"))throw new IllegalArgumentException("已有其他 Java 类型："+name);
            String location=folderPath(old,false)+name;
            if(parent!=call(old,"getParent")) {
                String folder=entry.path.replace('\\','/');
                location+=" → "+folder+(folder.endsWith("/")?"":"/")+name;
            }
            targets.put(location,old);
        }
        if(model!=null&&!model.editing()) {
            Object parent=resolve(model.path,true,false);
            Object old=parent==null?null:find(parent,model.name);
            if(old!=null) {
                if(!TABLE.equals(old.getClass().getName()))throw new IllegalArgumentException("目标位置已有其他节点："+model.name);
                targets.put("数据模型/"+String.join("/",path(model.path,true))+"/"+label(old),old);
            }
        }
        return targets;
    }

    static String folderPath(Object node,boolean model)throws Throwable {
        Deque<String> parts=new ArrayDeque<>();
        Object folder=call(node,"getParent");
        Object root=call(node,"getDOMRootNode");
        Object base=call(root,model?"getDataModelRoot":"getClassRoot");
        while(folder!=null&&folder!=base) {
            parts.addFirst(label(folder));
            folder=call(folder,"getParent");
        }
        parts.addFirst(model?"数据模型":"Class");
        return String.join("/",parts)+"/";
    }

    private Object resolve(String input,boolean model,boolean createMissing)throws Throwable {
        List<String> path=path(input,model);
        Object parent=call(root,model?"getDataModelRoot":"getClassRoot");
        for(int i=0;i<path.size();i++) {
            String name=path.get(i);
            String type=CLASS_FOLDER;
            if(model)type=i==path.size()-1?MODEL:DATA_FOLDER;
            Object node=find(parent,name);
            if(node==null) {
                if(!createMissing)return null;
                node=namedNode(type,name);
                attach(parent,node);
            }else if(!type.equals(node.getClass().getName())) {
                String expected=type.equals(MODEL)?"关系型数据模型":"文件夹";
                throw new IllegalArgumentException("路径冲突："+name+" 已存在，此处需要"+expected+"。");
            }
            parent=node;
        }
        return parent;
    }

    private static Object find(Object parent,String name)throws Throwable {
        Object found=null;
        for(Object child:(List<?>)call(parent,"getChildren")) {
            if(!name.equalsIgnoreCase(label(child)))continue;
            if(found!=null)throw new IllegalArgumentException("存在多个同名节点："+name);
            found=child;
        }
        return found;
    }

    private static void requireFree(Object parent,String name)throws Throwable {
        if(find(parent,name)!=null)throw new IllegalArgumentException("目标位置已存在："+name+"，请修改名称或路径。");
    }

    private Object namedNode(String type,String name)throws Throwable {
        Object node=create(loader,type);
        Map<String,Map<String,String>> data=attributes(node);
        setLabels(root,data,name);
        call(node,"setAttributeMap",null,data);
        return node;
    }

    private void attach(Object parent,Object node)throws Throwable {
        created.push(node);
        call(parent,"addChild",context,node);
        call(node,"nodeChanged",context);
    }

    private static final class JavaClass {
        final String path,source;
        final Map<String,List<Map<String,String>>> parts=new HashMap<>();
        final Map<String,String> descriptor;

        JavaClass(String path,String source,BeanClassEdit edit)throws Exception {
            this.path=path;
            this.source=source;
            descriptor=parse(source,parts);
            if(edit==null||edit.nativeStructure())descriptor.put(BEAN_STRUCTURE,"true");
            if("true".equals(descriptor.get(BEAN_STRUCTURE)))BeanDefinition.normalizeNativeStringFields(parts);
            if(descriptor.containsKey("nativeIssue")&&(edit==null||edit.requiresNative()))
                throw new IllegalArgumentException(descriptor.get("nativeIssue"));
        }
    }
}
