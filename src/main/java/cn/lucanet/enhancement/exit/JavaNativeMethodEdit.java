package cn.lucanet.enhancement.exit;

import java.util.*;
import javax.swing.text.JTextComponent;

import static cn.lucanet.enhancement.exit.JavaEditorContext.*;

final class JavaNativeMethodEdit extends JavaNativeEdit {
    private final Object method,folder;
    private final String name,body,signature;

    static void apply(JTextComponent text,JavaEditorContext context,String original,Map<String,String> plan)throws Throwable {
        int start=Integer.parseInt(plan.get("start")),end=Integer.parseInt(plan.get("end"));
        if(!text.getText().equals(original)||start<text.getSelectionStart()||end>text.getSelectionEnd()||start>=end)
            throw new IllegalStateException("选区已变化，请重新提取方法");
        new JavaNativeMethodEdit(text,context,original,plan,start,end).apply();
    }

    private JavaNativeMethodEdit(JTextComponent text,JavaEditorContext context,String original,Map<String,String> plan,
            int start,int end)throws Throwable {
        super(text,context,original,start,end,plan.get("insert"));
        folder=call(context.code,"getMethodPartFolder");
        name=plan.get("nativeMethod");
        ClassLoader loader=context.code.getClass().getClassLoader();
        Object editable=CustomJavaParts.constant(loader,"Part$Editability","EDITABLE");
        method=CustomJavaParts.method(loader,editable,plan.get("visibility"),plan.get("type"),name,
                optional(plan.get("parameters")),optional(plan.get("exceptions")),plan.get("body"));
        body=Objects.toString(call(method,"getBody"),"");
        signature=methodSignature(method);
    }

    private static String optional(String value){return value.isEmpty()?null:value;}

    @Override boolean modelMatches(boolean applied)throws Throwable {
        Object found=call(context.code,"getMethodPart",name);
        if(!applied)return found==null;
        return found==method&&containsMethod()&&signature.equals(methodSignature(method))
                &&body.equals(Objects.toString(call(method,"getBody"),""));
    }

    private boolean containsMethod()throws Throwable {
        return children(folder).stream().anyMatch(part->part==method);
    }

    @Override void changeModel(boolean add)throws Throwable {
        if(add&&!containsMethod()){
            call(context.code,"addMethodPart",method,null);
            if(!containsMethod())throw new IllegalStateException("Lucanet 未接受新方法 "+name);
        }
        if(!add&&containsMethod()){
            try{call(folder,"removeChild",null,method);}catch(NoSuchMethodException legacy){declared(folder,"a",null,method);}
            if(containsMethod())throw new IllegalStateException("Lucanet 未移除方法 "+name);
        }
    }

}
