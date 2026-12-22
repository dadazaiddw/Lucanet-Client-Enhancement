package cn.lucanet.enhancement.exit;

import java.lang.instrument.Instrumentation;
import java.util.*;
import org.objectweb.asm.*;

/** Hooks the source getter, native Class details and script tree interactions. */
final class CustomJavaTransformer {
    static final String CODE="com/lucanet/common/dom/script/java/JavaCode";
    static final String INTERACTION="com/lucanet/common/dom/base/section/AbstractDOMUserInteractionController";
    static final String EDITOR="com/lucanet/common/dom/script/java/JavaCodeEditor";
    static final String RENAME="com/lucanet/common/dom/script/elements/classes/ClassElement$ClassElementEditController";
    static final String EVENT="com/lucanet/lisa/widgets/treetable/LNTreeTableUserInteractionEvent";
    private static final String SECTION="com/lucanet/common/dom/base/section/";
    private static final String DETAIL=SECTION+"DOMExplorerDetailSection";
    private static final String NODE="com/lucanet/common/dom/base/node/AbstractDOMNode";
    private static final String NEW_MENU=SECTION+"DOMUserActions$NewNodeUserActionList";
    private static final String EDIT_CONTROLLER=SECTION+"AbstractDOMEditController";
    private static final String ACTION_LIST="com/lucanet/lisa/useraction/UserActionList";
    static boolean target(String name){return CODE.equals(name)||INTERACTION.equals(name)||EDITOR.equals(name)||RENAME.equals(name)
            ||NEW_MENU.equals(name)||EDIT_CONTROLLER.equals(name);}
    static void openAccess(Instrumentation instrumentation,Module module) {
        if(module==null||!module.isNamed())return;
        Set<Module> target=Set.of(CustomJavaTransformer.class.getModule());
        for(Module candidate:module.getLayer()==null?Set.of(module):module.getLayer().modules()) {
            Map<String,Set<Module>> access=new HashMap<>();
            for(String pkg:candidate.getPackages())if(pkg.startsWith("com.lucanet.common.dom.base")||pkg.startsWith("com.lucanet.common.dom.script")
                    ||pkg.startsWith("com.lucanet.lisa.widgets")||pkg.equals("com.lucanet.lisa.applicationframe.section.explorer")||pkg.equals("ln.xml")
                    ||pkg.equals("com.lucanet.lisa.useraction")||pkg.equals("com.lucanet.lisa.panelwidgets")
                    ||pkg.equals("com.lucanet.lisa.util")||pkg.equals("ln.ui_x.dialog")
                    ||pkg.equals("ln.base_data")||pkg.equals("ln.base_data.text")||pkg.equals("ln.base_data.num")
                    ||pkg.equals("ln.base_data.other")||pkg.equals("ln.base_data.connection")
                    ||pkg.equals("ln.base_data.time.point")||pkg.equals("ln.base_data.time.period"))access.put(pkg,target);
            if(!access.isEmpty())instrumentation.redefineModule(candidate,Set.of(),access,access,Set.of(),Map.of());
        }
    }
    static byte[] transform(String name,byte[] bytes) {
        ClassReader reader=new ClassReader(bytes);ClassWriter writer=new ClassWriter(reader,ClassWriter.COMPUTE_MAXS);int[] matches={0};
        reader.accept(new ClassVisitor(Opcodes.ASM9,writer){
            @Override public MethodVisitor visitMethod(int access,String method,String descriptor,String signature,String[] exceptions){
                MethodVisitor original=super.visitMethod(access,method,descriptor,signature,exceptions);
                boolean newMenu=NEW_MENU.equals(name)&&method.equals("<init>")
                        &&descriptor.equals("(L"+DETAIL+";L"+NODE+";[L"+NEW_MENU+"Entry;)V");
                boolean nodeMenu=EDIT_CONTROLLER.equals(name)&&method.equals("getUserActionList")
                        &&descriptor.equals("(L"+DETAIL+";)L"+ACTION_LIST+";");
                if(newMenu||nodeMenu) {
                    matches[0]++;
                    return menuHook(original,newMenu);
                }
                boolean source=CODE.equals(name)&&method.equals("getSourceCode")&&descriptor.equals("()Ljava/lang/String;");
                boolean interaction=INTERACTION.equals(name)&&method.equals("userInteracted")&&descriptor.equals("(L"+EVENT+";)V");
                boolean rename=RENAME.equals(name)&&method.equals("setElementName")&&descriptor.equals("(Lcom/lucanet/common/dom/base/DOMUIContext;Ljava/lang/String;)Ljava/util/List;");
                boolean usable=EDITOR.equals(name)&&method.equals("setUsable")&&descriptor.equals("(Z)V");
                boolean changed=EDITOR.equals(name)&&method.equals("javaCodeChanged")&&descriptor.equals("()V");
                boolean commit=EDITOR.equals(name)&&method.equals("commitChanges")&&descriptor.equals("()V");
                if(!source&&!interaction&&!rename&&!usable&&!changed&&!commit)return original;matches[0]++;
                return new MethodVisitor(Opcodes.ASM9,original){
                    @Override public void visitCode(){
                        super.visitCode();Label unchanged=new Label();boolean detail=usable||changed||commit;
                        String key=source?CustomJavaModel.SOURCE_HANDLER:rename?CustomJavaDetails.RENAME:detail?CustomJavaDetails.HANDLER:CustomJavaTypes.HANDLER;
                        String callback=source||rename?"java/util/function/Function":detail?"java/util/function/Predicate":"java/util/function/BiPredicate";
                        if(interaction){mv.visitVarInsn(Opcodes.ALOAD,1);mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL,EVENT,"getType","()I",false);mv.visitInsn(Opcodes.ICONST_4);mv.visitJumpInsn(Opcodes.IF_ICMPNE,unchanged);}
                        handler(key);mv.visitTypeInsn(Opcodes.INSTANCEOF,callback);mv.visitJumpInsn(Opcodes.IFEQ,unchanged);
                        handler(key);mv.visitTypeInsn(Opcodes.CHECKCAST,callback);mv.visitVarInsn(Opcodes.ALOAD,0);
                        if(source||rename){
                            mv.visitMethodInsn(Opcodes.INVOKEINTERFACE,callback,"apply","(Ljava/lang/Object;)Ljava/lang/Object;",true);
                            Label absent=new Label();mv.visitInsn(Opcodes.DUP);mv.visitJumpInsn(Opcodes.IFNULL,absent);mv.visitTypeInsn(Opcodes.CHECKCAST,source?"java/lang/String":"java/util/List");mv.visitInsn(Opcodes.ARETURN);
                            mv.visitLabel(absent);mv.visitFrame(Opcodes.F_SAME1,0,null,1,new Object[]{"java/lang/Object"});mv.visitInsn(Opcodes.POP);
                        }else if(detail){
                            mv.visitMethodInsn(Opcodes.INVOKEINTERFACE,callback,"test","(Ljava/lang/Object;)Z",true);mv.visitJumpInsn(Opcodes.IFEQ,unchanged);
                            if(usable){mv.visitInsn(Opcodes.ICONST_0);mv.visitVarInsn(Opcodes.ISTORE,1);}
                            else {if(changed){mv.visitVarInsn(Opcodes.ALOAD,0);mv.visitInsn(Opcodes.ICONST_0);mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL,EDITOR,"setUsable","(Z)V",false);}mv.visitInsn(Opcodes.RETURN);}
                        }else{
                            mv.visitVarInsn(Opcodes.ALOAD,1);mv.visitMethodInsn(Opcodes.INVOKEINTERFACE,callback,"test","(Ljava/lang/Object;Ljava/lang/Object;)Z",true);mv.visitJumpInsn(Opcodes.IFEQ,unchanged);
                            mv.visitVarInsn(Opcodes.ALOAD,1);mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL,EVENT,"consume","()V",false);mv.visitInsn(Opcodes.RETURN);
                        }
                        mv.visitLabel(unchanged);mv.visitFrame(Opcodes.F_SAME,0,null,0,null);
                    }
                    private void handler(String key){mv.visitLdcInsn(key);mv.visitMethodInsn(Opcodes.INVOKESTATIC,"javax/swing/UIManager","get","(Ljava/lang/Object;)Ljava/lang/Object;",false);}
                };
            }
        },0);
        if(matches[0]!=(EDITOR.equals(name)?3:1))throw new IllegalStateException("Unsupported custom Java contract: "+name);
        return writer.toByteArray();
    }

    // Append to the finished native submenu or node menu. The original return value stays on the stack.
    private static MethodVisitor menuHook(MethodVisitor original,boolean submenu) {
        return new MethodVisitor(Opcodes.ASM9,original) {
            @Override public void visitInsn(int opcode) {
                if(opcode==(submenu?Opcodes.RETURN:Opcodes.ARETURN)) {
                    Label done=new Label();
                    String callback="java/util/function/BiConsumer";
                    lookup();
                    mv.visitTypeInsn(Opcodes.INSTANCEOF,callback);
                    mv.visitJumpInsn(Opcodes.IFEQ,done);
                    if(submenu)mv.visitVarInsn(Opcodes.ALOAD,0);
                    else mv.visitInsn(Opcodes.DUP);
                    lookup();
                    mv.visitTypeInsn(Opcodes.CHECKCAST,callback);
                    mv.visitInsn(Opcodes.SWAP);
                    mv.visitInsn(Opcodes.ICONST_2);
                    mv.visitTypeInsn(Opcodes.ANEWARRAY,"java/lang/Object");
                    mv.visitInsn(Opcodes.DUP);
                    mv.visitInsn(Opcodes.ICONST_0);
                    mv.visitVarInsn(Opcodes.ALOAD,1);
                    mv.visitInsn(Opcodes.AASTORE);
                    mv.visitInsn(Opcodes.DUP);
                    mv.visitInsn(Opcodes.ICONST_1);
                    mv.visitVarInsn(Opcodes.ALOAD,submenu?2:0);
                    if(!submenu)mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL,EDIT_CONTROLLER,"getNode","()L"+NODE+";",false);
                    mv.visitInsn(Opcodes.AASTORE);
                    mv.visitMethodInsn(Opcodes.INVOKEINTERFACE,callback,"accept","(Ljava/lang/Object;Ljava/lang/Object;)V",true);
                    mv.visitLabel(done);
                    Object[] locals=submenu?new Object[]{NEW_MENU,DETAIL,NODE,"[L"+NEW_MENU+"Entry;"}:new Object[]{EDIT_CONTROLLER,DETAIL};
                    mv.visitFrame(Opcodes.F_FULL,locals.length,locals,submenu?0:1,submenu?null:new Object[]{ACTION_LIST});
                }
                super.visitInsn(opcode);
            }
            private void lookup() {
                mv.visitLdcInsn(BeanModelMenu.KEY);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC,"javax/swing/UIManager","get","(Ljava/lang/Object;)Ljava/lang/Object;",false);
            }
        };
    }
}
