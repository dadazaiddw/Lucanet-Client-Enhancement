package cn.lucanet.enhancement.exit;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Proxy;
import java.util.*;
import javax.swing.JComponent;

import static cn.lucanet.enhancement.exit.CustomJavaModel.*;

/** Draft column configurations are independent of the selected node until the wizard finishes. */
final class ModelColumns {
    private static final String PROPERTY="dataColumns";
    private static final String LISA="com.lucanet.lisa.";
    private static final String SCRIPT="com.lucanet.common.dom.script.";
    private static final String BASE="com.lucanet.common.dom.base.";
    private static final String DATA="ln.base_data.";
    String name="",path="数据模型/Model/";
    private final List<Object> columns=new ArrayList<>();
    private final List<String> unmatched=new ArrayList<>();
    private Object original,baseline;

    static ModelColumns read(Object table)throws Throwable {
        ModelColumns draft=new ModelColumns();
        draft.original=table;
        draft.name=BeanModelStore.label(table);
        draft.path=BeanModelStore.folderPath(table,true);
        Object metadata=call(table,"getColumnMetaData");
        draft.baseline=call(metadata,"createCopy");
        draft.columns.addAll((List<?>)call(call(metadata,"createCopy"),"toColumnList"));
        return draft;
    }

    boolean editing() { return original!=null; }

    // The native editor mutates individual configurations, including after Ctrl+S.
    List<Object> copyColumns()throws Throwable {
        List<Object> copy=new ArrayList<>(columns.size());
        for(Object column:columns) {
            Class<?> type=column.getClass();
            copy.add(create(type.getClassLoader(),SCRIPT+"elements.properties.ColumnConfiguration",column));
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    void update(Object context)throws Throwable {
        Object metadata=call(original,"getColumnMetaData");
        if(!baseline.equals(metadata)||!name.equals(BeanModelStore.label(original))||!path.equals(BeanModelStore.folderPath(original,true)))
            throw new IllegalArgumentException("表格定义已变化，请重新打开修改窗口。");
        List<Object> target=(List<Object>)call(metadata,"getColumnList");
        if(target.equals(columns))return;
        List<Object> replacement=copyColumns();
        List<?> before=new ArrayList<>(target);
        List<Object> rows=(List<Object>)call(original,"getRowList");
        List<?> examples=new ArrayList<>(rows);
        try {
            target.clear();
            target.addAll(replacement);
            // Lucanet's forced property operation rebuilds the name index and migrates example rows.
            call(call(original,"getEditController"),"setValue",context,PROPERTY,target);
            baseline=call(call(original,"getColumnMetaData"),"createCopy");
        }catch(Throwable failure) {
            try {
                target.clear();
                target.addAll(before);
                call(metadata,"syncColumnData");
                rows.clear();
                rows.addAll(examples);
                call(original,"nodeChanged",context);
            }catch(Throwable rollback){failure.addSuppressed(rollback);}
            throw failure;
        }
    }

    void add(ClassLoader loader,String name,String type)throws Throwable {
        String nativeType=nativeType(type);
        if(nativeType==null) {
            unmatched.add(name);
            nativeType="text.VarChar";
        }
        Class<?> data=Class.forName(DATA+nativeType,true,loader);
        Object value=MethodHandles.lookup().unreflectGetter(data.getField("TYPE")).invoke();
        Class<?> builder=Class.forName(SCRIPT+"elements.StaticDataTypeBuilder",true,loader);
        Class<?> dataType=Class.forName(DATA+"DataType",false,loader);
        Object fieldType=MethodHandles.lookup().unreflect(builder.getMethod("getStaticDataTypeBuilder",dataType)).invoke(value);
        columns.add(create(loader,SCRIPT+"elements.properties.ColumnConfiguration",name,fieldType));
    }

    String notice() {
        return unmatched.isEmpty()?"":"未匹配的属性已预填为字符串，请核对数据类型："+String.join("、",unmatched);
    }

    JComponent editor(Object root,Object context)throws Throwable {
        ClassLoader loader=root.getClass().getClassLoader();
        Class<?> contract=Class.forName(BASE+"detailpanel.DOMDPSectionModel",false,loader);
        Object model=create(loader,LISA+"panelwidgets.DefaultPanelModel");
        call(model,"set",PROPERTY,columns);
        Object folder=editing()?original:call(root,"getDataModelRoot");
        // Lucanet's column editor needs the script root for its searchable type tree. All
        // change events stay on this private panel model, including in-place list mutations.
        Object panel=Proxy.newProxyInstance(loader,new Class<?>[]{contract},(proxy,method,args)->{
            switch(method.getName()) {
                case "getCurrentNode":return folder;
                case "set":
                    if(args[1]!=columns) {
                        columns.clear();
                        columns.addAll((List<?>)args[1]);
                    }
                    return call(model,"firePropertyChange",PROPERTY);
                case "equals":return proxy==args[0];
                case "hashCode":return System.identityHashCode(proxy);
                default:return call(model,method.getName(),args==null?new Object[0]:args);
            }
        });
        Object columnModel=create(loader,SCRIPT+"util.DataColumnListEditorModel",panel,PROPERTY,context);
        JComponent editor=(JComponent)create(loader,LISA+"widgets.listeditor.ListEditor",columnModel);
        call(editor,"setUsable",true);
        return editor;
    }

    static void commit(JComponent editor)throws Throwable {
        Object table=call(editor,"getLNTable");
        if(Boolean.TRUE.equals(call(table,"isEditing")))call(table,"commitCellEditing");
        if(Boolean.TRUE.equals(call(table,"isEditing")))throw new IllegalArgumentException("请先完成当前单元格的编辑。");
    }

    void validate()throws Throwable {
        if(columns.isEmpty())throw new IllegalArgumentException("表格定义至少需要一列。");
        Set<String> used=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for(Object column:columns) {
            String name=(String)call(column,"getColumnName");
            if(name==null||name.isBlank())throw new IllegalArgumentException("列名称不能为空。");
            if(!used.add(name.strip()))throw new IllegalArgumentException("列名重复："+name);
            if(baseType(column).equals("Unknown"))throw new IllegalArgumentException("请选择数据类型："+name);
        }
    }

    void writeTo(Object table)throws Throwable {
        Object metadata=call(table,"getColumnMetaData");
        for(Object column:copyColumns())call(metadata,"addDataColumn",column);
        call(metadata,"syncColumnData");
    }

    List<BeanDefinition.Field> fields()throws Throwable {return fields(columns);}

    static List<BeanDefinition.Field> fields(List<?> configs)throws Throwable {
        List<BeanDefinition.Field> fields=new ArrayList<>();
        for(Object config:configs) {
            String name=(String)call(config,"getColumnName");
            fields.add(new BeanDefinition.Field(Objects.toString(name,""),javaType(baseType(config))));
        }
        return fields;
    }

    private static String baseType(Object column)throws Throwable {
        Object builder=call(column,"getDataTypeBuilder");
        if(builder==null)return "Unknown";
        Object type=call(call(builder,"getDataType"),"getBaseDataType");
        Class<?> owner=type.getClass().getEnclosingClass();
        return owner==null?type.getClass().getSimpleName():owner.getSimpleName();
    }

    private static String nativeType(String type) {
        String name=type.replace(" ","");
        if(name.startsWith("java.lang.")||name.startsWith("java.time.")||name.startsWith("java.math.")
                ||name.startsWith("ln.source.api."))name=name.substring(name.lastIndexOf('.')+1);
        switch(name) {
            case "String":case "Character":case "char":case "CharSequence":return "text.VarChar";
            case "byte":case "Byte":return "num.Int8";
            case "short":case "Short":return "num.Int16";
            case "int":case "Integer":return "num.Int32";
            case "long":case "Long":return "num.Int64";
            case "BigInteger":return "num.Decimal0";
            case "BigDecimal":return "num.Decimal2";
            case "float":case "Float":return "num.Float32";
            case "double":case "Double":return "num.Float64";
            case "boolean":case "Boolean":return "other.Bool";
            case "byte[]":case "Byte[]":return "other.Binary";
            case "LocalDate":case "Date":case "java.sql.Date":return "time.point.Date";
            case "LocalTime":case "Time":case "java.sql.Time":return "time.period.Time";
            case "LocalDateTime":case "DateTime":case "Instant":case "Timestamp":
            case "java.util.Date":case "java.sql.Timestamp":return "time.point.DateTime";
            case "RowFormat":case "Symbol":return "other."+name;
            case "HTTPConnectionConfig":case "LucaNetConnectionConfig":return "connection."+name;
            default:return null;
        }
    }

    private static String javaType(String type) {
        if(type.startsWith("Decimal"))return "BigDecimal";
        switch(type) {
            case "Int8":return "Byte";
            case "Int16":return "Short";
            case "Int32":return "Integer";
            case "Int64":return "Long";
            case "Float32":return "Float";
            case "Float64":return "Double";
            case "MonetaryItem":return "BigDecimal";
            case "Bool":return "Boolean";
            case "Binary":return "byte[]";
            case "Date":return "LocalDate";
            case "Time":return "LocalTime";
            case "DateTime":return "LocalDateTime";
            case "RowFormat":case "Symbol":case "HTTPConnectionConfig":case "LucaNetConnectionConfig":return type;
            default:return "String";
        }
    }
}
