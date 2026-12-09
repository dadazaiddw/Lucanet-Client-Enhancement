package cn.lucanet.enhancement.exit;

import com.sun.source.tree.*;
import com.sun.source.util.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.*;
import javax.lang.model.type.*;
import javax.lang.model.util.*;

/** Plans a call and its helper together using the attributed source of the owning class. */
final class JavaMethodExtraction {
    private static final Pattern TRIVIA = Pattern.compile("(?:\\s++|//[^\\r\\n]*+|/\\*(?s:.*?)\\*/)*");
    private final CompilationUnitTree unit;
    private final Trees trees;
    private final Elements elements;
    private final Types types;
    private final String source, newline;
    private final int base;
    private int from, to;

    JavaMethodExtraction(CompilationUnitTree unit, Trees trees, Elements elements, Types types,
            String source, int base, String text, int selectionStart, int selectionEnd) {
        this.unit=unit;
        this.trees=trees;
        this.elements=elements;
        this.types=types;
        this.source=source;
        this.base=base;
        newline=text.contains("\r\n")?"\r\n":"\n";
        from=selectionStart;
        to=selectionEnd;
    }

    List<Map<String,String>> plan(String name, boolean fullSource, boolean nativeMethod) {
        if(!SourceVersion.isIdentifier(name)||SourceVersion.isKeyword(name)||name.equals("yield"))
            return info("请输入有效的 Java 方法名");
        while(from<to&&Character.isWhitespace(source.charAt(from)))from++;
        while(to>from&&Character.isWhitespace(source.charAt(to-1)))to--;
        if(from==to)return info("请选择要提取的 Java 表达式或同一代码块中的完整语句");
        TreePath at=JavaGeneratedNames.at(unit,trees,from);
        TreePath methodPath=enclosingMethod(at);
        if(methodPath==null)return info("请选择当前方法体内的代码");
        MethodTree method=(MethodTree)methodPath.getLeaf();
        BlockTree body=method.getBody();
        if(body==null||from<=start(body)||to>=end(body))return info("选区需要位于同一个方法体内");
        TreePath ownerPath=methodPath.getParentPath();
        if(!(ownerPath.getLeaf() instanceof ClassTree)||(!fullSource&&(!nativeMethod||base!=start(body)+1)))
            return info("当前编辑器无法写入该方法所属的类");
        ClassTree owner=(ClassTree)ownerPath.getLeaf();
        TypeElement ownerType=(TypeElement)trees.getElement(ownerPath);
        if(ownerType==null||end(owner)<=to)return info("无法定位所属类的结束位置");
        if(name.contentEquals(owner.getSimpleName())||hasMethodName(ownerPath,ownerType,name))
            return info("该名称已用于所属类可见的方法，请输入其他方法名");

        List<TreePath> statements=statements(at,methodPath);
        TreePath expression=statements.isEmpty()?expression(at):null;
        if(statements.isEmpty()&&expression==null)return info("请完整选中表达式或同一代码块中的连续语句");

        ReturnTree returned=null;
        TypeMirror resultType=null;
        if(expression!=null)resultType=trees.getTypeMirror(expression);
        else if(statements.get(statements.size()-1).getLeaf() instanceof ReturnTree){
            returned=(ReturnTree)statements.get(statements.size()-1).getLeaf();
            if(returned.getExpression()!=null)resultType=((ExecutableElement)trees.getElement(methodPath)).getReturnType();
        }
        Usage usage=new Usage(returned);
        if(expression!=null)usage.scan(expression,null);
        else for(TreePath statement:statements)usage.scan(statement,null);
        if(usage.problem!=null)return info(usage.problem);

        String prefix="",suffix="";
        String extracted=reindent(source.substring(from,to));
        if(expression!=null){
            if(resultType==null||!declarable(resultType,false))return info("无法推断可声明的表达式返回类型");
            if(resultType.getKind()==TypeKind.VOID){
                if(!(expression.getParentPath().getLeaf() instanceof ExpressionStatementTree))return info("请选择完整的 void 调用语句");
            }else extracted="return "+extracted;
            extracted+=";";
        }else if(returned!=null){
            if(returned.getExpression()!=null)prefix="return ";
            else suffix=newline+indent(from)+"return;";
            suffix=";"+suffix;
        }else{
            Set<VariableElement> outputs=outputs(methodPath,usage.declared);
            if(outputs.size()>1)return info("选中的代码有多个局部变量在后续语句中使用，无法用一个返回值保留它们");
            if(!outputs.isEmpty()){
                VariableElement output=outputs.iterator().next();
                resultType=output.asType();
                VariableTree declaration=(VariableTree)trees.getTree(output);
                String modifiers=declaration.getModifiers().toString().replace('\n',' ').trim();
                if(output.getConstantValue()!=null)return info("后续语句使用了选区内的编译期常量，请把常量声明留在原方法中");
                prefix=(modifiers.isEmpty()?"":modifiers+" ")+resultType+" "+output.getSimpleName()+" = ";
                extracted+=newline+"return "+output.getSimpleName()+";";
            }
            suffix=";";
        }
        if(resultType!=null&&!declarable(resultType,false))return info("此返回类型无法在类的方法签名中声明");

        StringJoiner parameters=new StringJoiner(", "),arguments=new StringJoiner(", ");
        for(VariableElement variable:usage.inputs){
            if(usage.written.contains(variable))return info("选中的代码会修改外部局部变量 "+variable.getSimpleName()+"，请缩小或调整选区");
            if(!declarable(variable.asType(),false))return info("参数 "+variable.getSimpleName()+" 的类型无法在类的方法签名中声明");
            parameters.add(variable.asType()+" "+variable.getSimpleName());
            arguments.add(variable.getSimpleName());
        }
        String typeParameters=method.getTypeParameters().isEmpty()?"":
                method.getTypeParameters().stream().map(Object::toString).collect(Collectors.joining(", ","<","> "));
        String type=typeParameters+(resultType==null?"void":resultType);
        boolean isStatic=method.getModifiers().getFlags().contains(Modifier.STATIC);
        String exceptions=usage.exceptions.stream().map(Object::toString).collect(Collectors.joining(", "));
        String memberIndent=indent(start(method));
        if(memberIndent.isEmpty())memberIndent=indent(start(owner))+"    ";
        int insert=end(owner)-1;
        int lineStart=source.lastIndexOf('\n',insert-1)+1;
        boolean closingOnOwnLine=source.substring(lineStart,insert).isBlank();
        int insertion=closingOnOwnLine?lineStart:insert;
        String generated=(closingOnOwnLine?newline:newline+newline)+memberIndent+"private "+(isStatic?"static ":"")
                +type+" "+name+"("+parameters+")"+(exceptions.isEmpty()?"":" throws "+exceptions)+" {"+newline
                +indented(extracted,memberIndent+"    ")+newline+memberIndent+"}"+newline
                +(closingOnOwnLine?"":indent(start(owner)));
        Map<String,String> call=edit(from,to,prefix+name+"("+arguments+")"+suffix);
        if(fullSource)return List.of(call,edit(insertion,insertion,generated));
        call.put("nativeMethod",name);
        call.put("visibility",isStatic?"PRIVATE_STATIC":"PRIVATE");
        call.put("type",type);
        call.put("parameters",parameters.toString());
        call.put("exceptions",exceptions);
        call.put("body",extracted);
        call.put("memberOffset",String.valueOf(insertion));
        call.put("memberSource",generated);
        return List.of(call);
    }

    private boolean hasMethodName(TreePath owner,TypeElement type,String name){
        if(ElementFilter.methodsIn(elements.getAllMembers(type)).stream().anyMatch(method->method.getSimpleName().contentEquals(name)))return true;
        // A new method must not shadow a static import or an enclosing class's existing unqualified call.
        boolean[] used={false};
        new TreePathScanner<Void,Void>(){
            @Override public Void visitMethodInvocation(MethodInvocationTree call,Void unused){
                if(call.getMethodSelect() instanceof IdentifierTree&&((IdentifierTree)call.getMethodSelect()).getName().contentEquals(name))used[0]=true;
                return super.visitMethodInvocation(call,unused);
            }
        }.scan(owner,null);
        return used[0];
    }

    private TreePath enclosingMethod(TreePath at){
        for(TreePath p=at;p!=null;p=p.getParentPath()){
            if(p.getLeaf() instanceof MethodTree)return p;
            if(p.getLeaf() instanceof LambdaExpressionTree||p.getLeaf() instanceof ClassTree)return null;
        }
        return null;
    }

    private List<TreePath> statements(TreePath at,TreePath method){
        for(TreePath p=at;p!=method;p=p.getParentPath()){
            if(!(p.getLeaf() instanceof BlockTree))continue;
            List<TreePath> rows=new ArrayList<>();
            for(StatementTree statement:((BlockTree)p.getLeaf()).getStatements()){
                if(end(statement)<=from||start(statement)>=to)continue;
                if(!inside(statement)){rows.clear();break;}
                rows.add(new TreePath(p,statement));
            }
            if(!rows.isEmpty()&&trivia(from,start(rows.get(0).getLeaf()))&&trivia(end(rows.get(rows.size()-1).getLeaf()),to))return rows;
        }
        return List.of();
    }

    private TreePath expression(TreePath at){
        for(TreePath p=at;p!=null;p=p.getParentPath())
            if(p.getLeaf() instanceof ExpressionTree&&start(p.getLeaf())==from&&end(p.getLeaf())==to)return p;
        return null;
    }

    private Set<VariableElement> outputs(TreePath method,Set<VariableElement> declared){
        Set<VariableElement> outputs=new LinkedHashSet<>();
        if(!declared.isEmpty())new TreePathScanner<Void,Void>(){
            @Override public Void visitIdentifier(IdentifierTree n,Void unused){
                if(start(n)>=to){
                    Element variable=trees.getElement(getCurrentPath());
                    if(declared.contains(variable))outputs.add((VariableElement)variable);
                }
                return super.visitIdentifier(n,unused);
            }
        }.scan(method,null);
        return outputs;
    }

    private boolean declarable(TypeMirror type,boolean argument){
        switch(type.getKind()){
            case ARRAY:return declarable(((ArrayType)type).getComponentType(),false);
            case DECLARED:
                DeclaredType declared=(DeclaredType)type;
                NestingKind kind=((TypeElement)declared.asElement()).getNestingKind();
                return kind!=NestingKind.LOCAL&&kind!=NestingKind.ANONYMOUS
                        &&declared.getTypeArguments().stream().allMatch(parameter->declarable(parameter,true))
                        &&(declared.getEnclosingType().getKind()==TypeKind.NONE||declarable(declared.getEnclosingType(),false));
            case TYPEVAR:return SourceVersion.isIdentifier(((TypeVariable)type).asElement().getSimpleName());
            case WILDCARD:
                WildcardType wildcard=(WildcardType)type;
                return argument&&(wildcard.getExtendsBound()==null||declarable(wildcard.getExtendsBound(),false))
                        &&(wildcard.getSuperBound()==null||declarable(wildcard.getSuperBound(),false));
            default:return type.getKind().isPrimitive()||type.getKind()==TypeKind.VOID;
        }
    }

    private final class Usage extends TreePathScanner<Void,Void>{
        final Set<VariableElement> inputs=new LinkedHashSet<>(),declared=new HashSet<>(),written=new HashSet<>();
        final List<TypeMirror> exceptions=new ArrayList<>();
        final ReturnTree terminal;
        String problem;
        Usage(ReturnTree terminal){this.terminal=terminal;}

        @Override public Void visitVariable(VariableTree node,Void unused){
            Element element=trees.getElement(getCurrentPath());
            if(element instanceof VariableElement)declared.add((VariableElement)element);
            return super.visitVariable(node,unused);
        }
        @Override public Void visitIdentifier(IdentifierTree node,Void unused){
            Element element=trees.getElement(getCurrentPath());
            if(element instanceof VariableElement&&localVariable(element)){
                Tree declaration=trees.getTree(element);
                if(declaration==null||!inside(declaration)){
                    VariableElement variable=(VariableElement)element;
                    if(variable.getConstantValue()!=null)problem="选区依赖外部编译期常量，请一并选中常量声明";
                    else inputs.add(variable);
                }
            }
            if(element instanceof TypeElement&&((TypeElement)element).getNestingKind()==NestingKind.LOCAL)
                problem="选中的代码依赖方法内部声明的类型";
            return super.visitIdentifier(node,unused);
        }
        @Override public Void visitAssignment(AssignmentTree node,Void unused){write(node.getVariable());return super.visitAssignment(node,unused);}
        @Override public Void visitCompoundAssignment(CompoundAssignmentTree node,Void unused){write(node.getVariable());return super.visitCompoundAssignment(node,unused);}
        @Override public Void visitUnary(UnaryTree node,Void unused){
            switch(node.getKind()){
                case PREFIX_INCREMENT:case PREFIX_DECREMENT:case POSTFIX_INCREMENT:case POSTFIX_DECREMENT:write(node.getExpression());break;
                default:break;
            }
            return super.visitUnary(node,unused);
        }
        private void write(ExpressionTree target){
            TreePath path=new TreePath(getCurrentPath(),target);
            while(path.getLeaf() instanceof ParenthesizedTree)path=new TreePath(path,((ParenthesizedTree)path.getLeaf()).getExpression());
            Element element=trees.getElement(path);
            if(element instanceof VariableElement)written.add((VariableElement)element);
        }
        @Override public Void visitClass(ClassTree node,Void unused){problem="请将类型声明留在原方法中";return null;}
        @Override public Void visitLambdaExpression(LambdaExpressionTree node,Void unused){problem="请选择不跨越 Lambda 边界的代码";return null;}
        @Override public Void visitLiteral(LiteralTree node,Void unused){
            if(start(node)>=0&&source.startsWith("\"\"\"",start(node)))problem="选区包含 Java 文本块，请保留文本块的原有缩进";
            return super.visitLiteral(node,unused);
        }
        @Override public Void visitReturn(ReturnTree node,Void unused){
            if(node!=terminal)problem="选区包含会从原方法提前返回的语句";
            return super.visitReturn(node,unused);
        }
        @Override public Void visitBreak(BreakTree node,Void unused){checkJump(node.getLabel(),true);return null;}
        @Override public Void visitContinue(ContinueTree node,Void unused){checkJump(node.getLabel(),false);return null;}
        private void checkJump(Name label,boolean allowSwitch){
            for(TreePath p=getCurrentPath().getParentPath();p!=null;p=p.getParentPath()){
                Tree tree=p.getLeaf();
                boolean target=label!=null?tree instanceof LabeledStatementTree&&label.contentEquals(((LabeledStatementTree)tree).getLabel()):
                        tree instanceof ForLoopTree||tree instanceof EnhancedForLoopTree||tree instanceof WhileLoopTree
                        ||tree instanceof DoWhileLoopTree||allowSwitch&&tree instanceof SwitchTree;
                if(target&&inside(tree))return;
                if(target||tree instanceof MethodTree)break;
            }
            problem="选区中的 break 或 continue 跳到选区外";
        }
        @Override public Void visitMethodInvocation(MethodInvocationTree node,Void unused){
            String target=node.getMethodSelect().toString();
            if(target.equals("this")||target.equals("super")||target.endsWith(".super"))
                problem="构造器委托调用必须保留在原构造器中";
            TypeMirror method=trees.getTypeMirror(new TreePath(getCurrentPath(),node.getMethodSelect()));
            if(method instanceof ExecutableType)for(TypeMirror exception:((ExecutableType)method).getThrownTypes())throwing(exception);
            return super.visitMethodInvocation(node,unused);
        }
        @Override public Void visitNewClass(NewClassTree node,Void unused){
            Element constructor=trees.getElement(getCurrentPath());
            TypeMirror constructed=trees.getTypeMirror(getCurrentPath());
            if(constructor instanceof ExecutableElement&&constructed instanceof DeclaredType){
                ExecutableType signature=(ExecutableType)types.asMemberOf((DeclaredType)constructed,constructor);
                for(TypeMirror exception:signature.getThrownTypes())throwing(exception);
            }
            return super.visitNewClass(node,unused);
        }
        @Override public Void visitThrow(ThrowTree node,Void unused){
            TypeMirror type=trees.getTypeMirror(new TreePath(getCurrentPath(),node.getExpression()));
            if(type!=null&&type.getKind()!=TypeKind.NULL)throwing(type);
            return super.visitThrow(node,unused);
        }
        private void throwing(TypeMirror type){
            if(types.isSubtype(type,elements.getTypeElement("java.lang.RuntimeException").asType())
                    ||types.isSubtype(type,elements.getTypeElement("java.lang.Error").asType())||caughtInside(type))return;
            for(TypeMirror existing:exceptions)if(types.isSubtype(type,existing))return;
            for(Iterator<TypeMirror> existing=exceptions.iterator();existing.hasNext();)
                if(types.isSubtype(existing.next(),type))existing.remove();
            exceptions.add(type);
        }
        private boolean caughtInside(TypeMirror type){
            Tree child=getCurrentPath().getLeaf();
            for(TreePath p=getCurrentPath().getParentPath();p!=null&&inside(p.getLeaf());p=p.getParentPath()){
                if(p.getLeaf() instanceof TryTree){
                    TryTree statement=(TryTree)p.getLeaf();
                    if(child==statement.getBlock()||statement.getResources().contains(child))for(CatchTree clause:statement.getCatches()){
                        TreePath parameter=new TreePath(new TreePath(p,clause),clause.getParameter());
                        TypeMirror catcher=trees.getTypeMirror(new TreePath(parameter,clause.getParameter().getType()));
                        List<? extends TypeMirror> alternatives=catcher instanceof UnionType?((UnionType)catcher).getAlternatives():List.of(catcher);
                        for(TypeMirror alternative:alternatives)if(types.isSubtype(type,alternative))return true;
                    }
                }
                child=p.getLeaf();
            }
            return false;
        }
    }

    private static boolean localVariable(Element element){
        switch(element.getKind()){
            case PARAMETER:case LOCAL_VARIABLE:case RESOURCE_VARIABLE:case EXCEPTION_PARAMETER:return true;
            default:return element.getKind().name().equals("BINDING_VARIABLE");
        }
    }
    private String reindent(String code){
        String margin=indent(from);
        StringJoiner lines=new StringJoiner(newline);
        String[] original=code.split("\\r?\\n",-1);
        lines.add(original[0]);
        for(int i=1;i<original.length;i++)lines.add(original[i].startsWith(margin)?original[i].substring(margin.length()):original[i]);
        return lines.toString();
    }
    private String indented(String body,String margin){
        StringJoiner lines=new StringJoiner(newline);
        body.lines().forEach(line->lines.add(line.isBlank()?"":margin+line));
        return lines.toString();
    }
    private String indent(int at){
        int line=source.lastIndexOf('\n',at-1)+1;
        if(base>line&&at>=base)line=base;
        int end=line;
        while(end<at&&(source.charAt(end)==' '||source.charAt(end)=='\t'))end++;
        return source.substring(line,end);
    }
    private boolean trivia(int a,int b){return TRIVIA.matcher(source.subSequence(a,b)).matches();}
    private boolean inside(Tree node){return start(node)>=from&&end(node)>=start(node)&&end(node)<=to;}
    private int start(Tree node){return (int)trees.getSourcePositions().getStartPosition(unit,node);}
    private int end(Tree node){return (int)trees.getSourcePositions().getEndPosition(unit,node);}
    private Map<String,String> edit(int start,int end,String replacement){
        return new LinkedHashMap<>(Map.of("edit","true","start",String.valueOf(start-base),"end",String.valueOf(end-base),"insert",replacement));
    }
    private static List<Map<String,String>> info(String message){return List.of(Map.of("kind","info","label",message));}
}
