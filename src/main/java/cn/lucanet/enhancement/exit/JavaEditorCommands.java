package cn.lucanet.enhancement.exit;

import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.*;
import java.util.regex.*;
import javax.swing.*;
import javax.swing.text.*;

/** Windows command layer. Semantic commands are dispatched to the background compiler. */
final class JavaEditorCommands implements AutoCloseable {
    private static final String TOGGLE_CASE = "control shift U";
    private final JTextComponent text;private final BiConsumer<String,Runnable> bind;private final Consumer<Consumer<JTextComponent>> edit;
    private final BiConsumer<String,Boolean> request;private final Consumer<String> hint;
    private final Map<String,Runnable> actions=new LinkedHashMap<>();private final Deque<int[]> selections=new ArrayDeque<>();
    private final Deque<Integer> back=new ArrayDeque<>(),forward=new ArrayDeque<>();private int lastEdit;
    private final List<Object> highlights=new ArrayList<>();private JavaMultiSelection multiple;
    private String cycleSource,cyclePrefix,cycleValue;private int cycleStart,cycleIndex;private List<String> cycleWords;
    private long shiftTime;private final KeyEventDispatcher shiftKeys;
    private final List<JDialog> dialogs=new ArrayList<>();private boolean closed;
    JavaEditorCommands(JTextComponent text,BiConsumer<String,Runnable> bind,Consumer<Consumer<JTextComponent>> edit,BiConsumer<String,Boolean> request,Consumer<String> hint){
        this.text=text;this.bind=bind;this.edit=change->{if(!closed)edit.accept(change);};this.request=(operation,manual)->{if(!closed)request.accept(operation,manual);};this.hint=message->{if(!closed)hint.accept(message);};
        shiftKeys=event->{if(closed||event.getComponent()!=text)return false;if(event.getID()==KeyEvent.KEY_RELEASED&&event.getKeyCode()==KeyEvent.VK_SHIFT&&event.getModifiersEx()==0){long now=event.getWhen();if(shiftTime>0&&now-shiftTime<400){shiftTime=0;semantic("everywhere");}else shiftTime=now;}else if(event.getID()==KeyEvent.KEY_PRESSED&&event.getKeyCode()!=KeyEvent.VK_SHIFT)shiftTime=0;return false;};
    }
    private void command(String key,String title,Runnable run){Runnable active=()->{if(!closed)run.run();};bind.accept(key,active);actions.put(title+"   "+key.replace("control","Ctrl").replace("shift","Shift").replace("alt","Alt"),active);}
    void install(){
        command("control W","扩大选区",this::expand);command("control shift W","缩小选区",()->{if(!selections.isEmpty()){int[] r=selections.pop();text.select(r[0],r[1]);}});
        command(TOGGLE_CASE,"切换选区大小写",this::toggleCase);
        command("control shift ENTER","完成语句",()->edit.accept(JavaEditorCommands::completeStatement));
        command("control alt L","格式化",()->{
            if(JavaCodeFormatter.hasUnicodeEscapes(text.getText()))hint.accept("代码含 Unicode 转义，已保留原文；当前格式化暂不处理此类源码");
            else edit.accept(JavaEditorCommands::format);
        });
        command("control shift UP","上移语句",()->semantic("moveUp"));command("control shift DOWN","下移语句",()->semantic("moveDown"));
        command("alt SLASH","循环单词补全",this::cycle);
        command("alt J","选择下一个相同文本",()->occurrences(false));command("control alt shift J","选择全部相同文本",()->occurrences(true));
        command("alt shift J","取消最近选择",()->{if(multiple!=null)multiple.removeLast();});
        command("control shift A","查找操作",this::palette);
        command("control N","查找脚本类",()->semantic("classes"));command("control shift N","查找脚本源码文件",()->semantic("files"));
        command("control alt shift N","查找方法和字段",()->semantic("symbols"));command("control F12","当前代码结构",()->semantic("structure"));
        command("control shift B","跳到声明",()->semantic("declaration"));command("control alt B","查找实现",()->semantic("implementation"));command("control U","父类型或父方法",()->semantic("super"));
        command("control shift I","预览定义",()->semantic("definition"));command("control Q","符号文档",()->semantic("documentation"));
        command("alt F7","查找用法",()->semantic("usages"));command("control alt F7","预览用法",()->semantic("previewUsages"));command("control shift F7","高亮用法",()->semantic("highlight"));
        command("control alt LEFT","后退",()->navigate(back,forward));command("control alt RIGHT","前进",()->navigate(forward,back));
        command("control shift BACK_SPACE","上次编辑位置",()->jump(lastEdit));
        command("control F","查找",()->find(false));command("control R","替换",()->find(true));
        command("control shift F","脚本源码查找",()->semantic("search"));
        command("control shift R","指定选区替换",this::replaceScope);
        command("shift F6","符号重命名",()->semantic("rename"));
        command("control alt V","提取局部变量",()->semantic("extractVariable"));
        command("control alt C","提取常量",()->semantic("extractConstant"));
        command("control alt F","提取字段",()->semantic("extractField"));
        command("control alt N","内联局部变量",()->semantic("inline"));
        command("alt DELETE","安全删除",()->semantic("safeDelete"));
        command("control alt M","提取方法",()->semantic("extractMethod"));
        command("control F6","修改方法签名",()->semantic("signature"));
        command("control alt P","引入参数",()->semantic("parameter"));
        command("control alt shift T","重构菜单",this::refactorMenu);
        command("control alt T","包围代码",this::surroundMenu);command("control alt J","用模板包围",this::surroundMenu);
        command("control shift DELETE","解除包围",()->semantic("unwrap"));
        command("F2","下一个错误",()->semantic("nextError"));command("shift F2","上一个错误",()->semantic("previousError"));
        command("control F9","编译检查当前代码",()->semantic("check"));
        command("shift F10","运行当前脚本",()->{if(!JavaNativeCommands.run(text,false))hint.accept("当前窗口没有可用的 Lucanet 原生运行入口");});
        command("control shift F10","运行当前任务",()->{if(!JavaNativeCommands.run(text,true))hint.accept("先在脚本树选择可运行的任务");});
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(shiftKeys);
    }
    void includeEditorActions(){
        String[][] entries={{"control SPACE","普通补全"},{"control shift SPACE","类型匹配补全"},{"control J","Live Templates"},{"control P","参数提示"},{"control D","删除行"},{"control Y","复制行或选区"},{"control SLASH","行注释"},{"control shift SLASH","块注释"},{"alt shift UP","上移行"},{"alt shift DOWN","下移行"},{"shift ENTER","开始新行"},{"control shift J","合并行"},{"control alt O","整理导入"},{"alt ENTER","快速修复和导入"},{"alt INSERT","生成方法"},{"control O","重写方法"},{"control I","实现方法"},{"control B","放大或还原代码区"},{"alt shift BACK_SLASH","本地行内建议"}};
        for(String[] entry:entries){KeyStroke key=KeyStroke.getKeyStroke(entry[0]);Object id=text.getInputMap().get(key);if(id!=null&&text.getActionMap().get(id)!=null)actions.put(entry[1]+"   "+entry[0].replace("control","Ctrl").replace("shift","Shift").replace("alt","Alt"),()->{if(closed)return;Action action=text.getActionMap().get(id);if(action!=null)action.actionPerformed(new ActionEvent(text,ActionEvent.ACTION_PERFORMED,"palette"));});}
    }
    private static String operationTitle(String operation){
        switch(operation){
            case "classes":return "查找脚本类";
            case "files":return "查找脚本源码文件";
            case "symbols":return "查找方法和字段";
            case "structure":return "当前代码结构";
            case "declaration":return "跳到声明";
            case "definition":return "预览定义";
            case "implementation":return "查找实现";
            case "super":return "父类型或父方法";
            case "documentation":return "符号文档";
            case "usages":return "查找用法";
            case "previewUsages":return "预览用法";
            case "search":return "脚本源码查找";
            case "rename":return "符号重命名";
            case "signature":return "修改方法签名";
            case "extractVariable":return "提取局部变量";
            case "extractConstant":return "提取常量";
            case "extractField":return "提取字段";
            case "extractMethod":return "提取方法";
            case "parameter":return "引入参数";
            case "everywhere":return "搜索类、符号和操作";
            default:return "代码位置";
        }
    }
    private void semantic(String operation){
        if(closed)return;
        String prompt=null,initial="";
        switch(operation){
            case "search":prompt="在当前脚本 Class 源码中查找";break;
            case "rename":prompt="新符号名称";break;
            case "signature":prompt="现有参数名的新顺序（逗号分隔）";break;
            case "extractMethod":
                if(text.getSelectionStart()==text.getSelectionEnd()){hint.accept("请选择要提取的表达式或完整语句");return;}
                prompt="新方法名称";
                initial="extracted";
                break;
            case "extractVariable":case "extractConstant":case "extractField":prompt="新声明名称";break;
            case "parameter":prompt="新参数名称";break;
            default:break;
        }
        String value=null;
        if(prompt!=null){
            Document document=text.getDocument();
            String source=text.getText();
            int start=text.getSelectionStart(),end=text.getSelectionEnd();
            value=input(operationTitle(operation),prompt,initial);
            if(value==null||text.getDocument()!=document||!source.equals(text.getText())
                    ||start!=text.getSelectionStart()||end!=text.getSelectionEnd())return;
        }
        text.putClientProperty("lucanet.java.commandArgument",value);
        request.accept("ide:"+operation,true);
    }
    void changed(){lastEdit=text.getCaretPosition();selections.clear();}
    boolean escape(){boolean handled=multiple!=null&&multiple.active()||!highlights.isEmpty();if(multiple!=null){multiple.close();multiple=null;}for(Object tag:highlights)text.getHighlighter().removeHighlight(tag);highlights.clear();return handled;}
    boolean hasCarets(){return multiple!=null&&multiple.hasCarets();}
    private JavaMultiSelection caretSession(){
        if(!hasCarets()){
            escape();
            multiple=new JavaMultiSelection(text);
        }
        return multiple;
    }
    void toggleCaret(int at){if(at>=0&&at<=text.getDocument().getLength())caretSession().toggleCaret(at);}
    void selectColumn(Point anchor,Point dot){caretSession().selectColumn(anchor,dot);}
    void caretMoved(){if(hasCarets())multiple.caretMoved();}
    boolean handleCarets(KeyStroke stroke){
        return hasCarets() && !stroke.equals(KeyStroke.getKeyStroke(TOGGLE_CASE)) && multiple.key(stroke);
    }
    private void toggleCase(){
        if (hasCarets()) {
            multiple.toggleCase();
            return;
        }
        String selected = text.getSelectedText();
        if (selected == null) return;
        String converted = JavaEditing.convertCase(selected, JavaEditing.hasUpperCase(selected));
        if (converted.equals(selected)) return;
        edit.accept(editor -> {
            boolean backwards = editor.getCaretPosition() == editor.getSelectionStart();
            JavaEditing.replaceLiteral(editor, editor.getSelectionStart(), editor.getSelectionEnd(), converted);
            int end = editor.getSelectionEnd();
            int start = end - converted.length();
            if (start < 0) return;
            editor.setCaretPosition(backwards ? end : start);
            editor.moveCaretPosition(backwards ? start : end);
        });
    }
    @Override public void close(){if(closed)return;closed=true;escape();for(JDialog dialog:new ArrayList<>(dialogs))dialog.dispose();dialogs.clear();KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(shiftKeys);}
    // Modal dialogs run a nested EDT loop, so live settings can close them before the caller resumes.
    private Object dialog(JOptionPane pane,String title){
        if(closed)return null;JDialog dialog=pane.createDialog(text,title);dialogs.add(dialog);
        try{JavaEditorDialogs.fit(dialog,text,null,0);dialog.setVisible(true);return closed?null:pane.getValue();}finally{dialogs.remove(dialog);dialog.dispose();}
    }
    private String input(String title,String prompt,String initial){
        JOptionPane pane=new JOptionPane(prompt,JOptionPane.QUESTION_MESSAGE,JOptionPane.OK_CANCEL_OPTION);pane.setWantsInput(true);pane.setInitialSelectionValue(initial);
        Object result=dialog(pane,title);Object value=pane.getInputValue();
        return Objects.equals(result,JOptionPane.OK_OPTION)&&value!=JOptionPane.UNINITIALIZED_VALUE&&value!=null?value.toString():null;
    }
    private int confirm(Object message,String title){Object value=dialog(new JOptionPane(message,JOptionPane.QUESTION_MESSAGE,JOptionPane.OK_CANCEL_OPTION),title);return value instanceof Integer?(Integer)value:JOptionPane.CLOSED_OPTION;}
    private void jump(int at){back.push(text.getCaretPosition());forward.clear();text.setCaretPosition(Math.max(0,Math.min(at,text.getDocument().getLength())));text.requestFocusInWindow();}
    private void navigate(Deque<Integer> from,Deque<Integer> to){if(!from.isEmpty()){to.push(text.getCaretPosition());text.setCaretPosition(Math.min(from.pop(),text.getDocument().getLength()));}}
    private void expand(){String s=text.getText(),mask=JavaEditing.mask(s);int from=text.getSelectionStart(),to=text.getSelectionEnd();List<int[]> ranges=new ArrayList<>();
        int l=from,r=to;while(l>0&&Character.isJavaIdentifierPart(s.charAt(l-1)))l--;while(r<s.length()&&Character.isJavaIdentifierPart(s.charAt(r)))r++;ranges.add(new int[]{l,r});
        ranges.add(new int[]{JavaEditing.lineStart(s,from),JavaEditing.lineEnd(s,to)});Deque<Integer> stack=new ArrayDeque<>();
        for(int i=0;i<mask.length();i++){char c=mask.charAt(i);if("([{\"".indexOf(c)>=0)stack.push(i);else if(")]}".indexOf(c)>=0&&!stack.isEmpty()){int start=stack.pop();if(start<=from&&i>=to){ranges.add(new int[]{start+1,i});ranges.add(new int[]{start,i+1});}}}
        ranges.add(new int[]{0,s.length()});ranges.sort(Comparator.comparingInt(a->a[1]-a[0]));
        for(int[] range:ranges)if(range[0]<=from&&range[1]>=to&&(range[0]<from||range[1]>to)){selections.push(new int[]{from,to});text.select(range[0],range[1]);break;}}
    static void completeStatement(JTextComponent text){String s=text.getText();int at=JavaEditing.lineEnd(s,text.getCaretPosition()),from=JavaEditing.lineStart(s,at);String line=s.substring(from,at);if(!JavaEditing.codeAt(s,at))return;
        String code=JavaEditing.mask(line).stripTrailing();if(code.isEmpty())return;Deque<Character> stack=new ArrayDeque<>();for(char c:code.toCharArray()){if(c=='('||c=='[')stack.push(c);else if((c==')'||c==']')&&!stack.isEmpty())stack.pop();}
        StringBuilder end=new StringBuilder();while(!stack.isEmpty())end.append(stack.pop()=='('?')':']');
        String closed=code+end;boolean control=closed.stripLeading().matches("(?s)(?:if|for|while|switch|catch|synchronized)\\b.*");
        if(control&&!closed.endsWith("{")){String indent=line.substring(0,line.length()-line.stripLeading().length()),nl=s.contains("\r\n")?"\r\n":"\n";end.append(" {").append(nl).append(indent).append("    ");int caret=at+end.length();end.append(nl).append(indent).append('}');JavaEditing.replace(text,at,at,end.toString());text.setCaretPosition(caret);return;}
        if(!closed.endsWith(";")&&!closed.endsWith("{")&&!closed.endsWith("}")&&!closed.startsWith("@"))end.append(';');JavaEditing.replace(text,at,at,end.toString());}
    static void format(JTextComponent text){
        JavaCodeFormatter.format(text);
    }
    private void cycle(){String s=text.getText();int end=text.getCaretPosition();
        if(cycleSource==null||!s.equals(cycleSource)||end!=cycleStart+cycleValue.length()){
            int start=end;while(start>0&&Character.isJavaIdentifierPart(s.charAt(start-1)))start--;cycleStart=start;cyclePrefix=s.substring(start,end);LinkedHashSet<String> words=new LinkedHashSet<>();Matcher m=Pattern.compile("[\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*").matcher(s);while(m.find())if(m.group().startsWith(cyclePrefix)&&!m.group().equals(cyclePrefix))words.add(m.group());if(words.isEmpty())return;cycleWords=new ArrayList<>(words);cycleIndex=0;
        }else cycleIndex=(cycleIndex+1)%cycleWords.size();cycleValue=cycleWords.get(cycleIndex);edit.accept(t->JavaEditing.replace(t,cycleStart,end,cycleValue));cycleSource=text.getText();}
    private void occurrences(boolean all){if(multiple==null||!multiple.active())multiple=new JavaMultiSelection(text);multiple.add(all);}
    private void palette(){choose("查找操作",new ArrayList<>(actions.keySet()),name->actions.get(name).run());}
    void commandCompletion(){String source=text.getText();int at=text.getCaretPosition();choose("代码命令",new ArrayList<>(actions.keySet()),name->{if(source.equals(text.getText())){edit.accept(t->JavaEditing.replace(t,at-2,at,""));actions.get(name).run();}});}
    private void refactorMenu(){List<String> rows=new ArrayList<>();for(String name:actions.keySet())if(name.contains("提取")||name.contains("内联")||name.contains("重命名")||name.contains("安全删除")||name.contains("签名")||name.contains("引入参数"))rows.add(name);choose("重构",rows,name->actions.get(name).run());}
    private void surroundMenu(){choose("包围所选代码",List.of("if","if / else","try / catch","try / finally","while","for","synchronized","{ }"),kind->edit.accept(t->{
        int start=t.getSelectionStart(),end=t.getSelectionEnd();if(start==end)return;String source=t.getText(),nl=source.contains("\r\n")?"\r\n":"\n",line=source.substring(JavaEditing.lineStart(source,start),start),indent=line.substring(0,line.length()-line.stripLeading().length());String body=source.substring(start,end).replace(nl,nl+"    ");String head=kind.equals("if / else")?"if (true)":kind.startsWith("try")?"try":kind.equals("{ }")?"":kind.equals("for")?"for (int i = 0; i < 1; i++)":kind.equals("synchronized")?"synchronized (this)":kind+" (true)";
        String value=head+(head.isEmpty()?"{":" {")+nl+indent+"    "+body+nl+indent+"}";
        if(kind.equals("if / else"))value+=" else {"+nl+indent+"}";if(kind.equals("try / catch"))value+=" catch (Exception e) {"+nl+indent+"    throw new RuntimeException(e);"+nl+indent+"}";if(kind.equals("try / finally"))value+=" finally {"+nl+indent+"}";JavaEditing.replace(t,start,end,value);t.select(start,start+value.length());}));}
    void documentation(Map<String,String> row){documentation(row,operationTitle("documentation"));}
    private void documentation(Map<String,String> row,String title){if(closed||row==null)return;JTextArea body=new JTextArea(row.getOrDefault("documentation",row.getOrDefault("label","")+"\n"+row.getOrDefault("detail","")+"\n"+row.getOrDefault("origin","")));body.setEditable(false);body.setLineWrap(true);body.setWrapStyleWord(true);body.setFont(text.getFont());body.setRows(8);body.setColumns(55);dialog(new JOptionPane(new JScrollPane(body),JOptionPane.INFORMATION_MESSAGE),title);}
    void results(String operation,String snapshot,List<Map<String,String>> rows){
        if(closed||!snapshot.equals(text.getText())||rows.isEmpty())return;String op=operation.substring(4);Map<String,String> first=rows.get(0);
        if("info".equals(first.get("kind"))){hint.accept(first.get("label"));return;}
        if(first.containsKey("edit")){if(first.containsKey("prompt")){
            String value=input(operationTitle(op),first.get("prompt"),first.getOrDefault("default","value"));if(value==null)return;
            if(!value.matches("[\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*")){hint.accept("请输入有效的 Java 标识符");return;}
            if(!snapshot.equals(text.getText()))return;
            for(Map<String,String> row:rows)row.put("insert",row.get("insert").replace("__LUCANET_NAME__",value));
        }if(op.equals("extractMethod"))escape();edit.accept(t->{List<Map<String,String>> edits=new ArrayList<>(rows);edits.sort(Comparator.comparingInt((Map<String,String> row)->Integer.parseInt(row.get("start"))).reversed());for(Map<String,String> row:edits)JavaEditing.replace(t,Integer.parseInt(row.get("start")),Integer.parseInt(row.get("end")),row.get("insert"));});return;}
        String title=operationTitle(op);
        if(op.equals("documentation")||op.equals("definition")){documentation(first,title);return;}
        if(op.equals("highlight")){escape();for(Map<String,String> row:rows)try{if("true".equals(row.getOrDefault("local","true")))highlights.add(text.getHighlighter().addHighlight(Integer.parseInt(row.get("start")),Integer.parseInt(row.get("end")),new DefaultHighlighter.DefaultHighlightPainter(new Color(255,229,143))));}catch(BadLocationException ignored){}return;}
        if(op.equals("everywhere")){List<String> choices=new ArrayList<>(actions.keySet());Map<String,Map<String,String>> locations=new LinkedHashMap<>();for(int i=0;i<rows.size();i++){String label=(i+1)+"  "+rows.get(i).get("label");choices.add(label);locations.put(label,rows.get(i));}choose(title,choices,label->{if(actions.containsKey(label))actions.get(label).run();else if(snapshot.equals(text.getText()))go(locations.get(label),"搜索结果预览");});return;}
        if(rows.size()==1&&!Set.of("symbols","classes","files","structure","usages","previewUsages").contains(op)){go(first,title);return;}
        List<String> labels=new ArrayList<>();for(int i=0;i<rows.size();i++)labels.add((i+1)+"  "+rows.get(i).get("label"));choose(title,labels,label->{if(snapshot.equals(text.getText()))go(rows.get(Integer.parseInt(label.substring(0,label.indexOf(' ')))-1),title);});
    }
    private void replaceScope(){
        int start=text.getSelectionStart(),end=text.getSelectionEnd();if(start==end){hint.accept("先选中要批量替换的代码范围；整个当前代码可用 Ctrl+R");return;}
        String source=text.getText();JTextField search=new JTextField(),replacement=new JTextField();JPanel fields=new JPanel(new GridLayout(0,1));fields.add(new JLabel("在当前选区中查找"));fields.add(search);fields.add(new JLabel("替换为"));fields.add(replacement);
        if(confirm(fields,"选区替换")!=JOptionPane.OK_OPTION||search.getText().isEmpty())return;
        String selected=source.substring(start,end),needle=search.getText();int count=0;for(int at=selected.indexOf(needle);at>=0;at=selected.indexOf(needle,at+needle.length()))count++;
        if(count==0){hint.accept("选区中没有匹配文本");return;}
        String replaced=selected.replace(needle,replacement.getText());JTextArea preview=new JTextArea(replaced,16,65);preview.setEditable(false);preview.setFont(text.getFont());
        if(confirm(new JScrollPane(preview),"预览：替换选区中的 "+count+" 处匹配")==JOptionPane.OK_OPTION&&source.equals(text.getText()))edit.accept(t->{JavaEditing.replace(t,start,end,replaced);t.select(start,start+replaced.length());});
    }
    private void go(Map<String,String> row,String title){if(!"true".equals(row.getOrDefault("local","true"))){documentation(row,title);return;}jump(Integer.parseInt(row.get("start")));if(row.containsKey("end"))text.moveCaretPosition(Math.min(text.getDocument().getLength(),Integer.parseInt(row.get("end"))));}
    private void choose(String title,List<String> values,Consumer<String> select){
        if(closed)return;
        JDialog dialog=new JDialog(SwingUtilities.getWindowAncestor(text),title,Dialog.ModalityType.MODELESS);dialogs.add(dialog);dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);dialog.addWindowListener(new WindowAdapter(){@Override public void windowClosed(WindowEvent e){dialogs.remove(dialog);}});JTextField query=new JTextField();DefaultListModel<String> model=new DefaultListModel<>();JList<String> list=new JList<>(model);list.setFont(text.getFont());query.setFont(text.getFont());
        Runnable filter=()->{model.clear();String q=query.getText().toLowerCase(Locale.ROOT);for(String value:values)if(value.toLowerCase(Locale.ROOT).contains(q))model.addElement(value);if(!model.isEmpty())list.setSelectedIndex(0);};filter.run();query.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){public void insertUpdate(javax.swing.event.DocumentEvent e){filter.run();}public void removeUpdate(javax.swing.event.DocumentEvent e){filter.run();}public void changedUpdate(javax.swing.event.DocumentEvent e){}});
        Runnable accept=()->{if(closed||!dialog.isDisplayable())return;String value=list.getSelectedValue();if(value!=null){dialog.dispose();text.requestFocusInWindow();select.accept(value);}};query.addActionListener(e->accept.run());list.addMouseListener(new MouseAdapter(){@Override public void mouseClicked(MouseEvent e){if(e.getClickCount()==2)accept.run();}});
        for(String key:List.of("UP","DOWN")){query.getInputMap().put(KeyStroke.getKeyStroke(key),key);query.getActionMap().put(key,new AbstractAction(){public void actionPerformed(ActionEvent e){int next=Math.max(0,Math.min(model.size()-1,list.getSelectedIndex()+(key.equals("DOWN")?1:-1)));list.setSelectedIndex(next);list.ensureIndexIsVisible(next);}});}
        dialog.add(query,BorderLayout.NORTH);dialog.add(new JScrollPane(list));dialog.getRootPane().registerKeyboardAction(e->dialog.dispose(),KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_IN_FOCUSED_WINDOW);JavaEditorDialogs.fit(dialog,text,new Dimension(740,400),0);dialog.setVisible(true);query.requestFocusInWindow();
    }
    private void find(boolean replacing){JTextField search=new JTextField(text.getSelectedText()==null?"":text.getSelectedText()),replacement=new JTextField();JCheckBox sensitive=new JCheckBox("区分大小写",true);JPanel fields=new JPanel(new GridLayout(0,1));fields.add(new JLabel("查找文本"));fields.add(search);if(replacing){fields.add(new JLabel("替换为"));fields.add(replacement);}fields.add(sensitive);
        String[] options=replacing?new String[]{"下一个","替换当前","全部替换","关闭"}:new String[]{"下一个","关闭"};
        while(!closed){
            JOptionPane pane=new JOptionPane(fields,JOptionPane.PLAIN_MESSAGE,JOptionPane.DEFAULT_OPTION,null,options,options[0]){
                @Override public void selectInitialValue(){
                    super.selectInitialValue();
                    search.requestFocusInWindow();
                    search.selectAll();
                }
            };
            Object selected=dialog(pane,replacing?"当前代码替换":"当前代码查找");
            int choice=Arrays.asList(options).indexOf(selected);if(choice<0||choice==options.length-1)return;String needle=search.getText();if(needle.isEmpty())continue;String source=text.getText();Pattern p=Pattern.compile(Pattern.quote(needle),sensitive.isSelected()?0:Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);Matcher m=p.matcher(source);
            if(replacing&&choice==2){String result=m.replaceAll(Matcher.quoteReplacement(replacement.getText()));edit.accept(t->JavaEditing.replace(t,0,source.length(),result));return;}
            if(replacing&&choice==1&&text.getSelectedText()!=null&&p.matcher(text.getSelectedText()).matches()){edit.accept(t->t.replaceSelection(replacement.getText()));continue;}
            boolean found=m.find(text.getSelectionEnd());if(!found)found=m.find(0);if(found)text.select(m.start(),m.end());else hint.accept("没有找到匹配文本");
        }}
}
