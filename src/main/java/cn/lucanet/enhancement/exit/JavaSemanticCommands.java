package cn.lucanet.enhancement.exit;

import com.sun.source.tree.*;
import com.sun.source.util.*;
import java.util.*;
import java.util.regex.*;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.*;
import javax.lang.model.type.*;
import javax.lang.model.util.*;

/** Source-position edits and navigation using javac symbol identity, never text-only rename. */
final class JavaSemanticCommands {
    private final CompilationUnitTree unit;private final Trees trees;private final Elements elements;private final Types types;
    private final String source,text;private final int base,caret,from,to;private final Map<String,Object> input;private final TreePath path;
    JavaSemanticCommands(CompilationUnitTree unit,Trees trees,Elements elements,Types types,String source,int base,Map<String,Object> input){
        this.unit=unit;this.trees=trees;this.elements=elements;this.types=types;this.source=source;this.base=base;this.input=input;text=(String)input.getOrDefault("text","");
        caret=base+(Integer)input.getOrDefault("caret",0);from=base+(Integer)input.getOrDefault("selectionStart",caret-base);to=base+(Integer)input.getOrDefault("selectionEnd",caret-base);path=JavaGeneratedNames.at(unit,trees,Math.max(base,caret>base?caret-1:caret));
    }
    List<Map<String,String>> apply(String op){
        if(Set.of("classes","files","symbols","structure","everywhere").contains(op))return symbols(op);
        if(op.equals("search"))return search();
        if(op.equals("extractMethod"))return new JavaMethodExtraction(unit,trees,elements,types,source,base,text,from,to)
                .plan(argument(),Boolean.TRUE.equals(input.get("compilationUnit")),Boolean.TRUE.equals(input.get("nativeMethod")));
        if(path==null)return info("当前位置没有可解析的 Java 结构");
        if(op.equals("moveUp")||op.equals("moveDown"))return move(op.equals("moveUp")?-1:1);
        if(op.equals("unwrap"))return unwrap();
        if(op.startsWith("extract"))return extract(op);
        if(op.equals("parameter"))return parameter();
        Element symbol=trees.getElement(path);if(symbol==null&&path.getParentPath()!=null)symbol=trees.getElement(path.getParentPath());
        if(symbol==null)return info("请将光标放到可解析的符号上");
        switch(op){
            case "declaration":case "definition":return declaration(symbol);
            case "documentation":return documentation(symbol);
            case "usages":case "previewUsages":case "highlight":return usages(symbol);
            case "rename":return rename(symbol);
            case "safeDelete":return safeDelete(symbol);
            case "inline":return inline(symbol);
            case "super":return parent(symbol);
            case "implementation":return implementations(symbol);
            case "signature":return signature(symbol);
            default:return info("此操作需要当前脚本的可编辑源码上下文");
        }
    }
    private int start(Tree node){return (int)trees.getSourcePositions().getStartPosition(unit,node);}
    private int end(Tree node){return (int)trees.getSourcePositions().getEndPosition(unit,node);}
    private boolean local(int start,int end){return start>=base&&end>=start&&end<=base+text.length();}
    private String slice(Tree node){int a=start(node),b=end(node);return a>=0&&b>=a?source.substring(a,b):node.toString();}
    private static List<Map<String,String>> info(String message){return List.of(new LinkedHashMap<>(Map.of("kind","info","label",message)));}
    private Map<String,String> location(String label,int a,int b){Map<String,String> row=new LinkedHashMap<>();row.put("kind","navigation");row.put("label",label);row.put("start",String.valueOf(Math.max(0,a-base)));row.put("end",String.valueOf(Math.max(0,b-base)));row.put("local",String.valueOf(local(a,b)));return row;}
    private Map<String,String> edit(int a,int b,String value){if(!local(a,b))throw new IllegalArgumentException("操作超出当前可编辑代码，请在完整源码窗口使用");Map<String,String> row=new LinkedHashMap<>(Map.of("edit","true","start",String.valueOf(a-base),"end",String.valueOf(b-base),"insert",value));return row;}
    private List<Map<String,String>> symbols(String operation){
        List<Map<String,String>> rows=new ArrayList<>();Set<CompilationUnitTree> units=new LinkedHashSet<>();units.add(unit);
        Object other=input.get("sources");if(!operation.equals("structure")&&other instanceof Map)for(Map.Entry<?,?> entry:((Map<?,?>)other).entrySet()){
            TypeElement type=elements.getTypeElement(String.valueOf(entry.getKey()));
            if(type!=null&&trees.getPath(type)!=null)units.add(trees.getPath(type).getCompilationUnit());
        }
        for(CompilationUnitTree current:units){
            String file=current.getSourceFile().getName();file=file.substring(Math.max(file.lastIndexOf('/'),file.lastIndexOf('\\'))+1);final String filename=file;
            if(operation.equals("files")){Map<String,String> row=location(filename,base,base);row.put("local",String.valueOf(current==unit));row.put("documentation",current.toString());rows.add(row);continue;}
            new TreePathScanner<Void,Void>(){
                private void add(Tree tree,String name,String category){
                    int a=(int)trees.getSourcePositions().getStartPosition(current,tree),b=(int)trees.getSourcePositions().getEndPosition(current,tree);
                    if(a<0||b<a||operation.equals("structure")&&!local(a,b))return;
                    Map<String,String> row=location(name+" · "+filename+":"+current.getLineMap().getLineNumber(a),a,Math.min(b,a+name.length()));
                    row.put("category",category);row.put("local",String.valueOf(current==unit&&local(a,b)));row.put("documentation",tree.toString());rows.add(row);
                }
                @Override public Void visitClass(ClassTree n,Void p){if(!operation.equals("symbols"))add(n,n.getSimpleName().toString(),"class");return super.visitClass(n,p);}
                @Override public Void visitMethod(MethodTree n,Void p){if(!operation.equals("classes"))add(n,n.getName()+"("+n.getParameters()+")","method");return super.visitMethod(n,p);}
                @Override public Void visitVariable(VariableTree n,Void p){if(!operation.equals("classes")&&getCurrentPath().getParentPath().getLeaf() instanceof ClassTree)add(n,n.getName()+" : "+n.getType(),"field");return super.visitVariable(n,p);}
            }.scan(current,null);
        }
        return rows;
    }
    private List<Map<String,String>> search(){String query=(String)input.getOrDefault("commandArgument","");if(query.isBlank())return info("请输入要在当前脚本中查找的文本");List<Map<String,String>> rows=new ArrayList<>();searchIn(text,query,true,"当前代码",rows);Object others=input.get("sources");if(others instanceof Map)for(Map.Entry<?,?> e:((Map<?,?>)others).entrySet())searchIn(String.valueOf(e.getValue()),query,false,String.valueOf(e.getKey()),rows);return rows;}
    private void searchIn(String value,String query,boolean local,String name,List<Map<String,String>> rows){for(int at=value.indexOf(query);at>=0;at=value.indexOf(query,at+query.length())){int line=value.lastIndexOf('\n',at)+1,end=value.indexOf('\n',at);if(end<0)end=value.length();Map<String,String> row=location(name+" · "+value.substring(line,end),base+at,base+at+query.length());row.put("local",String.valueOf(local));row.put("documentation",value);rows.add(row);if(rows.size()>=500)break;}}
    private List<Map<String,String>> declaration(Element symbol){TreePath declaration=trees.getPath(symbol);if(declaration==null)return documentation(symbol);Tree tree=declaration.getLeaf();CompilationUnitTree owner=declaration.getCompilationUnit();int a=(int)trees.getSourcePositions().getStartPosition(owner,tree),b=(int)trees.getSourcePositions().getEndPosition(owner,tree);Map<String,String> row=location(symbol.toString(),a,b);row.put("local",String.valueOf(owner==unit&&local(a,b)));row.put("documentation",tree.toString());return List.of(row);}
    private List<Map<String,String>> documentation(Element symbol){String doc=elements.getDocComment(symbol);Map<String,String> row=location(symbol.toString(),-1,-1);row.put("local","false");row.put("documentation",symbol.getModifiers()+" "+symbol.asType()+"\n"+symbol.getEnclosingElement()+"."+symbol+(doc==null?"\n当前依赖未携带可用源码文档。":"\n\n"+doc));return List.of(row);}
    private List<int[]> references(Element symbol,boolean includeDeclaration){List<int[]> result=new ArrayList<>();new TreePathScanner<Void,Void>(){
        private void add(Tree n,String name){if(symbol.equals(trees.getElement(getCurrentPath()))){int a=start(n),b=end(n);if(n instanceof MemberSelectTree||n instanceof MemberReferenceTree)a=b-name.length();if(a>=0&&b>=a)result.add(new int[]{a,b});}}
        @Override public Void visitIdentifier(IdentifierTree n,Void p){add(n,n.getName().toString());return super.visitIdentifier(n,p);}
        @Override public Void visitMemberSelect(MemberSelectTree n,Void p){add(n,n.getIdentifier().toString());return super.visitMemberSelect(n,p);}
        @Override public Void visitMemberReference(MemberReferenceTree n,Void p){add(n,n.getName().toString());return super.visitMemberReference(n,p);}
    }.scan(unit,null);if(includeDeclaration){Tree tree=trees.getTree(symbol);if(tree!=null){int a=start(tree),b=end(tree);if(a>=0&&b>=a){String code=JavaIntelligence.mask(source.substring(a,b));Matcher m=Pattern.compile("(?<![\\w$])"+Pattern.quote(symbol.getSimpleName().toString())+"(?![\\w$])").matcher(code);while(m.find()){int finish=a+m.end();if(tree instanceof MethodTree){int next=finish;while(next<source.length()&&Character.isWhitespace(source.charAt(next)))next++;if(next>=source.length()||source.charAt(next)!='(')continue;}result.add(new int[]{a+m.start(),finish});break;}}}}return result;}
    private List<Map<String,String>> usages(Element symbol){List<Map<String,String>> rows=new ArrayList<>();for(int[] r:references(symbol,true)){Map<String,String> row=location(symbol.getSimpleName()+" · 行 "+unit.getLineMap().getLineNumber(r[0]),r[0],r[1]);row.put("documentation",source.substring(Math.max(0,source.lastIndexOf('\n',r[0])+1),source.indexOf('\n',r[1])<0?source.length():source.indexOf('\n',r[1])));rows.add(row);}return rows;}
    private String argument(){return String.valueOf(input.getOrDefault("commandArgument","")).trim();}
    private boolean validName(String value){return SourceVersion.isIdentifier(value)&&!SourceVersion.isKeyword(value);}
    private boolean confined(Element symbol){return symbol.getKind()==ElementKind.LOCAL_VARIABLE||symbol.getKind()==ElementKind.PARAMETER||symbol.getKind()==ElementKind.EXCEPTION_PARAMETER||symbol.getModifiers().contains(Modifier.PRIVATE);}
    private List<Map<String,String>> rename(Element symbol){String name=argument();if(!validName(name))return info("请输入有效的新 Java 标识符");if(!confined(symbol))return info("公开成员和类型可能被其他脚本引用；请先在完整源码中处理全部调用方");
        Tree tree=trees.getTree(symbol);if(tree==null)return info("依赖库符号不可修改");for(Element member:symbol.getEnclosingElement().getEnclosedElements())if(member!=symbol&&member.getSimpleName().contentEquals(name))return info("此名称已被同一作用域的成员使用");
        Matcher conflict=Pattern.compile("\\b"+Pattern.quote(name)+"\\b").matcher(JavaIntelligence.mask(source));if(conflict.find()&&!symbol.getSimpleName().contentEquals(name))return info("新名称在当前类中已出现，请选择不会遮蔽已有引用的名称");List<Map<String,String>> rows=new ArrayList<>();for(int[] r:references(symbol,true))rows.add(edit(r[0],r[1],name));return rows;}
    private List<Map<String,String>> safeDelete(Element symbol){if(!confined(symbol))return info("无法证明其他脚本没有引用该公开符号，未执行删除");if(!references(symbol,false).isEmpty())return info("该符号仍有引用，请先查看用法");Tree n=trees.getTree(symbol);if(n==null)return info("无法删除依赖库中的声明");if(n instanceof VariableTree&&((VariableTree)n).getInitializer()!=null&&!pure(((VariableTree)n).getInitializer()))return info("初始化表达式可能有副作用，不能安全删除");return List.of(edit(start(n),end(n),""));}
    private boolean pure(Tree n){if(n instanceof LiteralTree||n instanceof IdentifierTree)return true;if(n instanceof ParenthesizedTree)return pure(((ParenthesizedTree)n).getExpression());return false;}
    private List<Map<String,String>> inline(Element symbol){Tree n=trees.getTree(symbol);if(symbol.getKind()!=ElementKind.LOCAL_VARIABLE||!(n instanceof VariableTree))return info("仅支持可证明安全的局部变量内联");ExpressionTree value=((VariableTree)n).getInitializer();if(value==null||!(value instanceof LiteralTree))return info("为保持求值次数与顺序，只自动内联字面量初始化的局部变量");List<Map<String,String>> rows=new ArrayList<>();for(int[] r:references(symbol,false)){
        TreePath use=JavaGeneratedNames.at(unit,trees,r[0]);Tree parent=use==null||use.getParentPath()==null?null:use.getParentPath().getLeaf();if(parent instanceof AssignmentTree||parent instanceof CompoundAssignmentTree||parent instanceof UnaryTree)return info("变量存在写入，不能直接内联");rows.add(edit(r[0],r[1],slice(value)));}rows.add(edit(start(n),end(n),""));return rows;}
    private TreePath enclosing(Class<?> type){for(TreePath p=path;p!=null;p=p.getParentPath())if(type.isInstance(p.getLeaf()))return p;return null;}
    private List<Map<String,String>> parent(Element symbol){TypeElement owner=symbol instanceof TypeElement?(TypeElement)symbol:symbol.getEnclosingElement() instanceof TypeElement?(TypeElement)symbol.getEnclosingElement():null;if(owner==null)return info("当前位置没有父类型");List<Map<String,String>> rows=new ArrayList<>();for(TypeMirror type:types.directSupertypes(owner.asType())){Element parent=types.asElement(type);if(parent!=null){if(symbol instanceof ExecutableElement)for(Element member:elements.getAllMembers((TypeElement)parent))if(member instanceof ExecutableElement&&elements.overrides((ExecutableElement)symbol,(ExecutableElement)member,owner))rows.addAll(declaration(member));else{}else rows.addAll(declaration(parent));}}return rows;}
    private List<Map<String,String>> implementations(Element symbol){List<Map<String,String>> rows=new ArrayList<>();new TreePathScanner<Void,Void>(){
        @Override public Void visitClass(ClassTree n,Void p){Element e=trees.getElement(getCurrentPath());if(symbol instanceof TypeElement&&e instanceof TypeElement&&!e.equals(symbol)&&types.isSubtype(e.asType(),symbol.asType()))rows.addAll(declaration(e));return super.visitClass(n,p);}
        @Override public Void visitMethod(MethodTree n,Void p){Element e=trees.getElement(getCurrentPath());if(symbol instanceof ExecutableElement&&e instanceof ExecutableElement&&e.getEnclosingElement() instanceof TypeElement&&elements.overrides((ExecutableElement)e,(ExecutableElement)symbol,(TypeElement)e.getEnclosingElement()))rows.addAll(declaration(e));return super.visitMethod(n,p);}
    }.scan(unit,null);return rows.isEmpty()?info("当前可分析源码中没有实现；外部库可通过文档查看签名"):rows;}
    private List<Map<String,String>> move(int direction){TreePath p=path;while(p!=null&&p.getParentPath()!=null){Tree parent=p.getParentPath().getLeaf();List<? extends Tree> siblings=parent instanceof BlockTree?((BlockTree)parent).getStatements():parent instanceof ClassTree?((ClassTree)parent).getMembers():List.of();int index=siblings.indexOf(p.getLeaf());if(index>=0){int other=index+direction;if(other<0||other>=siblings.size())return info("已经到达当前结构的边界");Tree a=siblings.get(Math.min(index,other)),b=siblings.get(Math.max(index,other));int start=start(a),middle=end(a),next=start(b),end=end(b);if(start<0||middle>next||end<next)return info("无法确定语句边界");return List.of(edit(start,end,source.substring(next,end)+source.substring(middle,next)+source.substring(start,middle)));}p=p.getParentPath();}return info("此处没有可移动的同级语句");}
    private List<Map<String,String>> unwrap(){for(TreePath p=path;p!=null;p=p.getParentPath()){
        Tree n=p.getLeaf();BlockTree body=null;if(n instanceof IfTree&&((IfTree)n).getElseStatement()==null&&((IfTree)n).getThenStatement() instanceof BlockTree)body=(BlockTree)((IfTree)n).getThenStatement();
        else if(n instanceof BlockTree&&p.getParentPath()!=null&&p.getParentPath().getLeaf() instanceof BlockTree)body=(BlockTree)n;
        if(body!=null)return List.of(edit(start(n),end(n),source.substring(start(body)+1,end(body)-1).strip()));
    }return info("仅可解除独立代码块或没有 else 的 if；资源、异常和循环语义需人工处理");}
    private TreePath selectedExpression(){if(from==to)return null;TreePath p=JavaGeneratedNames.at(unit,trees,from);for(;p!=null;p=p.getParentPath())if(p.getLeaf() instanceof ExpressionTree&&start(p.getLeaf())==from&&end(p.getLeaf())==to)return p;return null;}
    private List<Map<String,String>> extract(String op){TreePath selected=selectedExpression();if(selected==null)return info("请完整选中一个 Java 表达式后提取");TypeMirror type=trees.getTypeMirror(selected);if(type==null||type.getKind()==TypeKind.ERROR||type.getKind()==TypeKind.VOID||type.getKind()==TypeKind.NULL)return info("无法推断可声明的表达式类型");String name=argument();if(!validName(name))return info("请输入有效的声明名称");if(Pattern.compile("\\b"+Pattern.quote(name)+"\\b").matcher(JavaIntelligence.mask(source)).find())return info("名称已在当前源码中使用");
        String expression=source.substring(from,to);TreePath statement=selected;while(statement!=null&&!(statement.getLeaf() instanceof StatementTree))statement=statement.getParentPath();
        if(statement==null||statement.getParentPath()==null||!(statement.getParentPath().getLeaf() instanceof BlockTree))return info("提取要求表达式位于独立代码块内");
        if(op.equals("extractVariable")){
            // Avoid hoisting out of conditional evaluation, loop headers or lambda bodies.
            for(TreePath p=selected;p!=statement;p=p.getParentPath())if(p.getLeaf() instanceof ConditionalExpressionTree||p.getLeaf() instanceof LambdaExpressionTree||p.getLeaf().getKind()==Tree.Kind.CONDITIONAL_AND||p.getLeaf().getKind()==Tree.Kind.CONDITIONAL_OR)return info("此表达式有条件求值，不能安全地前移");
            if(statement.getLeaf() instanceof ForLoopTree||statement.getLeaf() instanceof WhileLoopTree||statement.getLeaf() instanceof DoWhileLoopTree||statement.getLeaf() instanceof EnhancedForLoopTree)return info("循环条件中的表达式不能移到循环外");
            if(!(selected.getLeaf() instanceof LiteralTree)){TreePath parent=selected.getParentPath();while(parent!=null&&parent.getLeaf() instanceof ParenthesizedTree)parent=parent.getParentPath();if(parent!=statement||!(statement.getLeaf() instanceof ReturnTree||statement.getLeaf() instanceof VariableTree||statement.getLeaf() instanceof ThrowTree||statement.getLeaf() instanceof ExpressionStatementTree))return info("仅自动前移完整的初始化、返回或独立表达式，避免改变其他子表达式的求值顺序");}
            int at=start(statement.getLeaf());if(at<from&&!pure(selected.getLeaf())&&source.substring(at,from).contains("("))return info("此处前移可能改变其他调用的求值顺序，未修改源码");String indent=indent(at);return List.of(edit(from,to,name),edit(at,at,type+" "+name+" = "+expression+";"+newline()+indent));
        }
        TreePath owner=selected;while(owner!=null&&!(owner.getLeaf() instanceof ClassTree))owner=owner.getParentPath();if(owner==null||base!=0||!Boolean.TRUE.equals(input.get("compilationUnit")))return info("成员提取请在完整源码窗口使用");
        ClassTree cls=(ClassTree)owner.getLeaf();int insert=end(cls)-1;
        if(op.equals("extractConstant")||op.equals("extractField")){
            if(!(selected.getLeaf() instanceof LiteralTree))return info("字段/常量自动提取仅接受字面量，避免改变初始化时机或依赖局部变量");String modifiers=op.equals("extractConstant")?"private static final ":"private ";return List.of(edit(from,to,name),edit(insert,insert,newline()+"    "+modifiers+type+" "+name+" = "+expression+";"+newline()));
        }
        return info("该表达式不支持此提取操作");
    }
    private String newline(){return text.contains("\r\n")?"\r\n":"\n";}
    private String indent(int at){int line=source.lastIndexOf('\n',at)+1,p=line;while(p<at&&(source.charAt(p)==' '||source.charAt(p)=='\t'))p++;return source.substring(line,p);}
    private List<Map<String,String>> signature(Element symbol){if(!(symbol instanceof ExecutableElement)||!symbol.getModifiers().contains(Modifier.PRIVATE))return info("签名变更仅限当前源码的 private 方法");MethodTree method=(MethodTree)trees.getTree(symbol);if(method==null)return info("无法修改库方法");String[] order=argument().split(",");List<? extends VariableTree> params=method.getParameters();if(order.length!=params.size())return info("输入现有参数名的新顺序，以逗号分隔；新增参数请用引入参数");List<Integer> indices=new ArrayList<>();for(String name:order){int at=-1;for(int i=0;i<params.size();i++)if(params.get(i).getName().contentEquals(name.trim()))at=i;if(at<0||indices.contains(at))return info("参数名必须完整且不重复");indices.add(at);}if(params.isEmpty())return info("当前方法没有参数");List<Map<String,String>> edits=new ArrayList<>();List<String> declarations=new ArrayList<>();for(int i:indices)declarations.add(slice(params.get(i)));edits.add(edit(start(params.get(0)),end(params.get(params.size()-1)),String.join(", ",declarations)));
        final boolean[] unsafe={false};new TreePathScanner<Void,Void>(){@Override public Void visitMethodInvocation(MethodInvocationTree n,Void p){if(symbol.equals(trees.getElement(getCurrentPath()))){if(n.getArguments().size()!=indices.size()||n.getArguments().stream().anyMatch(arg->!pure(arg))){unsafe[0]=true;return null;}List<String> args=new ArrayList<>();for(int i:indices)args.add(slice(n.getArguments().get(i)));edits.add(edit(start(n.getArguments().get(0)),end(n.getArguments().get(n.getArguments().size()-1)),String.join(", ",args)));}return super.visitMethodInvocation(n,p);}@Override public Void visitMemberReference(MemberReferenceTree n,Void p){if(symbol.equals(trees.getElement(getCurrentPath())))unsafe[0]=true;return super.visitMemberReference(n,p);}}.scan(unit,null);return unsafe[0]?info("方法引用或有副作用的实参需要人工调整，未更改签名"):edits;}
    private List<Map<String,String>> parameter(){
        TreePath selected=selectedExpression(),methodPath=enclosing(MethodTree.class);String name=argument();
        if(base!=0||!Boolean.TRUE.equals(input.get("compilationUnit"))||selected==null||methodPath==null)return info("在完整源码中选中字面量表达式后引入参数");
        MethodTree method=(MethodTree)methodPath.getLeaf();Element symbol=trees.getElement(methodPath);TypeMirror type=trees.getTypeMirror(selected);
        if(symbol==null||!symbol.getModifiers().contains(Modifier.PRIVATE)||!(selected.getLeaf() instanceof LiteralTree)||type==null||type.getKind()==TypeKind.NULL||!validName(name))return info("仅支持 private 方法中字面量的参数提取，保持调用方求值语义");
        if(Pattern.compile("\\b"+Pattern.quote(name)+"\\b").matcher(JavaIntelligence.mask(source)).find())return info("参数名已在当前源码出现");
        int insert;
        if(method.getParameters().isEmpty()){int open=source.indexOf('(',start(method));insert=open+1;}else insert=end(method.getParameters().get(method.getParameters().size()-1));
        List<Map<String,String>> rows=new ArrayList<>();rows.add(edit(insert,insert,(method.getParameters().isEmpty()?"":", ")+type+" "+name));rows.add(edit(from,to,name));String initial=source.substring(from,to);final boolean[] unsafe={false};
        new TreePathScanner<Void,Void>(){
            @Override public Void visitMethodInvocation(MethodInvocationTree n,Void p){if(symbol.equals(trees.getElement(getCurrentPath()))){int at=end(n)-1;rows.add(edit(at,at,(n.getArguments().isEmpty()?"":", ")+initial));}return super.visitMethodInvocation(n,p);}
            @Override public Void visitMemberReference(MemberReferenceTree n,Void p){if(symbol.equals(trees.getElement(getCurrentPath())))unsafe[0]=true;return super.visitMemberReference(n,p);}
        }.scan(unit,null);return unsafe[0]?info("该方法存在方法引用，需要人工更新目标接口，未修改源码"):rows;
    }
}
