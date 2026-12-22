package cn.lucanet.enhancement.exit;

import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableColumn;

import cn.lucanet.enhancement.exit.BeanDefinition.Field;
import cn.lucanet.enhancement.exit.BeanDefinition.Option;

import static cn.lucanet.enhancement.exit.BeanModelStyle.*;

/** One editable field list and one selection column for each enabled generation option. */
final class BeanForm extends JPanel {
    private static final int OPTIONS_START=4;
    final BeanDefinition bean=new BeanDefinition();
    final JTextField name=new JTextField();
    private final JTextField path=new JTextField(bean.path);
    private final JTextField builderName=new JTextField();
    private final JTextField builderPath=new JTextField(bean.builderPath);
    private final JPanel builder=BeanModelDialog.names("Builder 名称",builderName,builderPath);
    private final Fields model=new Fields();
    private final JTable table=new JTable(model);
    private final BeanTypeEditor types;
    private final BeanTypeEditor visibility=new BeanTypeEditor(Field.VISIBILITIES);
    private final Map<Option,JCheckBox> toggles=new EnumMap<>(Option.class);
    private String previousDefault="";

    BeanForm(Collection<String> scriptTypes) {
        super(new BorderLayout(0,12));
        List<String> choices=new ArrayList<>(BeanTypeEditor.COMMON_TYPES);
        choices.addAll(scriptTypes);
        types=new BeanTypeEditor(choices);
        JPanel header=new JPanel();
        header.setLayout(new BoxLayout(header,BoxLayout.Y_AXIS));
        header.add(BeanModelDialog.names("类名称",name,path));
        JPanel options=new JPanel(new GridLayout(0,3,12,6));
        options.setBorder(BorderFactory.createEmptyBorder(12,0,12,0));
        for(Option option:Option.values())options.add(optionToggle(option));
        header.add(options);
        builder.setVisible(false);
        header.add(builder);
        add(header,BorderLayout.NORTH);
        name.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { update(); }
            @Override public void removeUpdate(DocumentEvent event) { update(); }
            @Override public void changedUpdate(DocumentEvent event) { update(); }
            private void update() {
                String next=name.getText().strip()+"Builder";
                if(builderName.getText().equals(previousDefault))builderName.setText(next);
                previousDefault=next;
            }
        });
        builderName.setText("Builder");
        previousDefault="Builder";
        JPanel center=new JPanel(new BorderLayout(0,10));
        JPanel actions=new JPanel();
        actions.setLayout(new BoxLayout(actions,BoxLayout.X_AXIS));
        JButton add=button("添加属性",false),remove=button("删除所选",false);
        actions.add(add);
        actions.add(Box.createHorizontalStrut(10));
        actions.add(remove);
        remove.setEnabled(false);
        table.getSelectionModel().addListSelectionListener(event->remove.setEnabled(table.getSelectedRowCount()>0));
        add.addActionListener(event->addField());
        remove.addActionListener(event->removeFields());
        center.add(actions,BorderLayout.NORTH);
        table.setName("beanFields");
        table.putClientProperty("terminateEditOnFocusLost",true);
        table.getTableHeader().setReorderingAllowed(false);
        KeyStroke down=KeyStroke.getKeyStroke(KeyEvent.VK_DOWN,0);
        ActionListener nextRow=table.getActionForKeyStroke(down);
        table.registerKeyboardAction(event->{
            int last=table.getRowCount()-1;
            if(last>=0&&table.getSelectionModel().getLeadSelectionIndex()==last&&table.isRowSelected(last)) {
                addField();
            }else if(nextRow!=null)nextRow.actionPerformed(event);
        },down,WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        styleTable();
        table.setFillsViewportHeight(true);
        JScrollPane scroll=new JScrollPane(table);
        scroll.setBorder(BorderFactory.createLineBorder(LINE));
        scroll.getViewport().addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) { fitColumns(); }
        });
        configureColumns();
        center.add(scroll);
        add(center);
    }

    private JCheckBox optionToggle(Option option) {
        JCheckBox toggle=check(option.label);
        toggles.put(option,toggle);
        toggle.addActionListener(event->{
            stopEditing();
            if(toggle.isSelected())bean.enabled.add(option);
            else bean.enabled.remove(option);
            if(option==Option.BUILDER)builder.setVisible(toggle.isSelected());
            model.visible=new ArrayList<>(bean.enabled);
            model.fireTableStructureChanged();
            configureColumns();
            revalidate();
        });
        return toggle;
    }

    private boolean allSelected(Option option) {
        boolean any=false;
        for(Field field:bean.fields)if(field.supports(option)) {
            if(!field.selected.contains(option))return false;
            any=true;
        }
        return any;
    }

    private void styleTable() {
        table.setFont(FONT);
        table.setForeground(INK);
        table.setBackground(Color.WHITE);
        table.setGridColor(LINE);
        table.setSelectionBackground(SELECTED);
        table.setSelectionForeground(INK);
        table.setRowHeight(table.getFontMetrics(FONT).getHeight()+13);
        table.setShowHorizontalLines(false);
        JTextField nameEditor=new JTextField();
        input(nameEditor);
        nameEditor.setBorder(fieldBorder(true,false));
        table.setDefaultEditor(String.class,new DefaultCellEditor(nameEditor));
        table.setDefaultRenderer(String.class,new DefaultTableCellRenderer() {
            private boolean showArrow;
            @Override public Component getTableCellRendererComponent(JTable grid,Object value,boolean selected,boolean focus,int row,int col) {
                super.getTableCellRendererComponent(grid,value,selected,focus,row,col);
                showArrow=col==1||col==2;
                if(col==3&&value.toString().isEmpty())setToolTipText(bean.fields.get(row).isString()
                        ?"直接填写文本，自动添加双引号。留空则不赋值。":"填写 Java 初始值，例如 0、true，留空则不赋值。");
                else setToolTipText(value.toString());
                setBackground(focus?Color.WHITE:rowColor(selected,row));
                setBorder(fieldBorder(focus,showArrow));
                return this;
            }
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if(showArrow)BeanTypeEditor.arrow(this,g);
            }
        });
        JCheckBox editor=check("");
        editor.setOpaque(true);
        editor.setBorderPainted(true);
        editor.setHorizontalAlignment(SwingConstants.CENTER);
        table.setDefaultEditor(Boolean.class,new DefaultCellEditor(editor));
        JCheckBox cell=check("");
        cell.setOpaque(true);
        cell.setBorderPainted(true);
        cell.setHorizontalAlignment(SwingConstants.CENTER);
        table.setDefaultRenderer(Boolean.class,(grid,value,selected,focus,row,col)->{
            cell.setEnabled(model.isCellEditable(row,col));
            cell.setSelected(Boolean.TRUE.equals(value));
            cell.setBackground(focus?Color.WHITE:rowColor(selected,row));
            cell.setBorder(focus?CELL_FOCUS:null);
            return cell;
        });
        styleHeader();
        model.addTableModelListener(event->table.getTableHeader().repaint());
    }

    List<Object> snapshot() {
        List<Object> state=new ArrayList<>();
        state.add(name.getText());
        state.add(path.getText());
        state.add(Set.copyOf(bean.enabled));
        if(bean.enabled.contains(Option.BUILDER))state.add(List.of(builderName.getText(),builderPath.getText()));
        for(Field field:bean.fields) {
            state.add(List.of(field.name,field.type,field.visibility,field.value,Set.copyOf(field.selected)));
        }
        return state;
    }

    private static Color rowColor(boolean selected,int row) {
        if(selected)return SELECTED;
        return row%2==0?new Color(0xE5F1F5):new Color(0xF2F8FA);
    }

    private void styleHeader() {
        JLabel title=label("");
        title.setHorizontalAlignment(SwingConstants.CENTER);
        JCheckBox all=check("");
        all.setIconTextGap(6);
        all.setHorizontalAlignment(SwingConstants.CENTER);
        all.setBorderPainted(true);
        table.getTableHeader().setFont(FONT.deriveFont(Font.BOLD,16f));
        for(JComponent component:List.of(title,all)) {
            component.setFont(table.getTableHeader().getFont());
            component.setBackground(HEADER);
            component.setForeground(Color.WHITE);
            component.setOpaque(true);
            component.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0,0,0,1,LINE),
                    BorderFactory.createEmptyBorder(8,4,8,4)));
        }
        table.getTableHeader().setDefaultRenderer((grid,value,selected,focus,row,col)->{
            if(col<OPTIONS_START) {
                title.setText(value.toString());
                return title;
            }
            all.setText(value.toString());
            all.setSelected(allSelected(model.visible.get(col-OPTIONS_START)));
            all.setToolTipText("全选或取消本列所有属性");
            return all;
        });
        table.getTableHeader().addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                int column=table.columnAtPoint(event.getPoint());
                if(column<OPTIONS_START||!SwingUtilities.isLeftMouseButton(event))return;
                stopEditing();
                Option option=model.visible.get(column-OPTIONS_START);
                boolean select=!allSelected(option);
                for(Field field:bean.fields) {
                    if(!field.supports(option))continue;
                    if(select)field.selected.add(option);
                    else field.selected.remove(option);
                }
                if(!bean.fields.isEmpty())model.fireTableRowsUpdated(0,bean.fields.size()-1);
            }
        });
    }

    private void configureColumns() {
        int[] minimum={90,139,126,165};
        int[] preferred={142,175,201,184};
        for(int i=0;i<model.getColumnCount();i++) {
            TableColumn column=table.getColumnModel().getColumn(i);
            int width=table.getFontMetrics(table.getTableHeader().getFont()).stringWidth(model.getColumnName(i))+36;
            column.setMinWidth(i<OPTIONS_START?minimum[i]:width);
            column.setPreferredWidth(i<OPTIONS_START?preferred[i]:width);
        }
        table.getColumnModel().getColumn(1).setCellEditor(types);
        table.getColumnModel().getColumn(2).setCellEditor(visibility);
        fitColumns();
    }

    private void fitColumns() {
        if(!(table.getParent() instanceof JViewport))return;
        int minimum=0;
        for(int i=0;i<table.getColumnCount();i++)minimum+=table.getColumnModel().getColumn(i).getMinWidth();
        table.setAutoResizeMode(minimum>table.getParent().getWidth()?JTable.AUTO_RESIZE_OFF:JTable.AUTO_RESIZE_ALL_COLUMNS);
    }

    private void addField() {
        stopEditing();
        int index=bean.fields.size();
        bean.fields.add(new Field("","String"));
        model.fireTableRowsInserted(index,index);
        table.changeSelection(index,0,false,false);
        if(table.editCellAt(index,0))table.getEditorComponent().requestFocusInWindow();
    }

    private void removeFields() {
        stopEditing();
        int[] rows=table.getSelectedRows();
        for(int i=rows.length-1;i>=0;i--)bean.fields.remove(rows[i]);
        model.fireTableDataChanged();
    }

    private void stopEditing() {
        if(table.isEditing()&&!table.getCellEditor().stopCellEditing())
            throw new IllegalArgumentException("请先完成当前单元格的编辑。");
    }

    void load(String typeName,List<Field> fields) {
        stopEditing();
        name.setText(typeName);
        bean.fields.clear();
        bean.fields.addAll(fields);
        model.fireTableDataChanged();
    }

    void edit(BeanClassEdit edit,String folder)throws Throwable {
        edit.load(bean);
        name.setText(bean.name);
        path.setText(folder);
        name.setEditable(false);
        path.setEditable(false);
        for(Option option:bean.enabled)toggles.get(option).setSelected(true);
        model.visible=new ArrayList<>(bean.enabled);
        model.fireTableStructureChanged();
        configureColumns();
    }

    void commit() {
        stopEditing();
        bean.name=name.getText().strip();
        bean.path=path.getText().strip();
        bean.builderName=builderName.getText().strip();
        bean.builderPath=builderPath.getText().strip();
    }

    private final class Fields extends AbstractTableModel {
        List<Option> visible=List.of();
        @Override public int getRowCount() { return bean.fields.size(); }
        @Override public int getColumnCount() { return OPTIONS_START+visible.size(); }
        @Override public String getColumnName(int column) {
            if(column==0)return "属性名";
            if(column==1)return "类型";
            if(column==2)return "可见性";
            if(column==3)return "数值";
            switch(visible.get(column-OPTIONS_START)) {
                case EQUALITY:return "equals / hash";
                default:return visible.get(column-OPTIONS_START).label;
            }
        }
        @Override public Class<?> getColumnClass(int column) { return column<OPTIONS_START?String.class:Boolean.class; }
        @Override public boolean isCellEditable(int row,int column) {
            return column<OPTIONS_START||bean.fields.get(row).supports(visible.get(column-OPTIONS_START));
        }
        @Override public Object getValueAt(int row,int column) {
            Field field=bean.fields.get(row);
            if(column==0)return field.name;
            if(column==1)return field.type;
            if(column==2)return field.visibility;
            if(column==3)return field.value;
            return isCellEditable(row,column)&&field.selected.contains(visible.get(column-OPTIONS_START));
        }
        @Override public void setValueAt(Object value,int row,int column) {
            Field field=bean.fields.get(row);
            String text=Objects.toString(value,"").strip();
            if(column==0)field.name=text;
            else if(column==1)field.type=text;
            else if(column==2)field.visibility=Field.visibilityLabel(text);
            else if(column==3)field.value=field.isString()?Objects.toString(value,""):text;
            else if(Boolean.TRUE.equals(value))field.selected.add(visible.get(column-OPTIONS_START));
            else field.selected.remove(visible.get(column-OPTIONS_START));
            fireTableRowsUpdated(row,row);
        }
    }
}
