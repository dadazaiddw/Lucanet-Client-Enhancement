package cn.lucanet.enhancement.exit;

import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.TableCellEditor;

import static cn.lucanet.enhancement.exit.BeanModelStyle.*;

/** Keep the text field authoritative so custom, generic and array types survive focus changes. */
final class BeanTypeEditor extends AbstractCellEditor implements TableCellEditor {
    static final List<String> COMMON_TYPES=List.of(
            "String","Integer","Long","Boolean","BigDecimal","Double","LocalDate","LocalDateTime","LocalTime","byte[]",
            "int","long","boolean","double","float","byte","short","char","Float","Byte","Short","Character","BigInteger",
            "Date","Instant","Duration","ZonedDateTime","OffsetDateTime","Timestamp","java.util.Date","java.sql.Date",
            "Object","Number","CharSequence","UUID","List","ArrayList","Set","HashSet","Map","HashMap","Collection",
            "Optional","String[]","Symbol","RowFormat","HTTPConnectionConfig","LucaNetConnectionConfig");
    private final Set<String> types=new LinkedHashSet<>();
    private final JPopupMenu popup=new JPopupMenu();
    private final JList<String> matches=new JList<>();
    private final JTextField field=new JTextField() {
        @Override protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            arrow(this,g);
        }
    };
    private boolean editing;

    BeanTypeEditor(Collection<String> choices) {
        for(String name:choices)if(name!=null&&!name.isBlank())types.add(name);
        input(field);
        field.setBorder(fieldBorder(true,true));
        matches.setFont(FONT);
        matches.setForeground(INK);
        matches.setSelectionBackground(SELECTED);
        matches.setSelectionForeground(INK);
        matches.setFixedCellHeight(32);
        matches.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        matches.setFocusable(false);
        matches.setBorder(BorderFactory.createEmptyBorder(0,6,0,6));
        JScrollPane scroll=new JScrollPane(matches);
        scroll.setBorder(null);
        scroll.setFocusable(false);
        scroll.getVerticalScrollBar().setFocusable(false);
        popup.setFocusable(false);
        popup.setBorder(BorderFactory.createLineBorder(LINE));
        popup.add(scroll);
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { filter(); }
            @Override public void removeUpdate(DocumentEvent event) { filter(); }
            @Override public void changedUpdate(DocumentEvent event) { filter(); }
            private void filter() {
                if(editing)EventQueue.invokeLater(()->showMatches(field.getText().strip()));
            }
        });
        field.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) {
                if(event.getX()>=field.getWidth()-28)showMatches("");
            }
        });
        matches.addMouseListener(new MouseAdapter() {
            @Override public void mouseReleased(MouseEvent e) {
                if(SwingUtilities.isLeftMouseButton(e)&&matches.getSelectedIndex()>=0)choose();
            }
        });
        // Let the table handle Down when the list has been dismissed or has no matches.
        field.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN,0),"nextMatch");
        field.getActionMap().put("nextMatch",new AbstractAction() {
            @Override public boolean isEnabled() { return popup.isVisible(); }
            @Override public void actionPerformed(ActionEvent event) { move(1); }
        });
        bind(KeyEvent.VK_UP,()->move(-1));
        bind(KeyEvent.VK_ENTER,this::choose);
        bind(KeyEvent.VK_ESCAPE,()->{
            if(popup.isVisible())popup.setVisible(false);
            else cancelCellEditing();
        });
        field.addHierarchyListener(event->{
            if(!field.isShowing())popup.setVisible(false);
        });
    }

    static void arrow(Component cell,Graphics graphics) {
        Graphics2D g=(Graphics2D)graphics.create();
        g.translate(cell.getWidth()-18,cell.getHeight()/2);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(HEADER);
        g.setStroke(new BasicStroke(2f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
        g.drawPolyline(new int[]{-5,0,5},new int[]{-2,3,-2},3);
        g.dispose();
    }

    private void bind(int key,Runnable action) {
        field.registerKeyboardAction(event->action.run(),KeyStroke.getKeyStroke(key,0),JComponent.WHEN_FOCUSED);
    }

    private void showMatches(String input) {
        if(!editing||!field.isShowing())return;
        String query=input.toLowerCase(Locale.ROOT);
        List<String> results=new ArrayList<>(),partial=new ArrayList<>();
        for(String type:types) {
            String lower=type.toLowerCase(Locale.ROOT);
            if(lower.startsWith(query))results.add(type);
            else if(lower.contains(query))partial.add(type);
        }
        results.addAll(partial);
        if(results.isEmpty()) {
            popup.setVisible(false);
            return;
        }
        matches.setListData(results.toArray(new String[0]));
        int index=results.indexOf(field.getText().strip());
        // A bare "static" or "final" still denotes package access when confirmed with Enter.
        if(index<0&&!query.isEmpty())index=results.indexOf("package "+query);
        if(index<0&&!query.isEmpty())index=0;
        matches.setSelectedIndex(index);
        int rows=Math.min(8,results.size());
        popup.setPopupSize(Math.max(254,field.getWidth()),rows*matches.getFixedCellHeight()+2);
        if(!popup.isVisible())popup.show(field,0,field.getHeight());
        matches.ensureIndexIsVisible(index<rows?0:index);
    }

    private void move(int offset) {
        if(!popup.isVisible())showMatches("");
        int index=Math.max(0,Math.min(matches.getModel().getSize()-1,matches.getSelectedIndex()+offset));
        matches.setSelectedIndex(index);
        matches.ensureIndexIsVisible(index);
    }

    private void choose() {
        if(popup.isVisible()&&matches.getSelectedValue()!=null)field.setText(matches.getSelectedValue());
        stopCellEditing();
    }

    @Override public Component getTableCellEditorComponent(JTable table,Object value,boolean selected,int row,int column) {
        field.setText(Objects.toString(value,""));
        field.selectAll();
        editing=true;
        EventQueue.invokeLater(()->{
            if(editing&&field.isShowing()) {
                field.requestFocusInWindow();
                field.selectAll();
                showMatches("");
            }
        });
        return field;
    }

    @Override public Object getCellEditorValue() { return field.getText(); }
    @Override public boolean stopCellEditing() {
        editing=false;
        popup.setVisible(false);
        return super.stopCellEditing();
    }
    @Override public void cancelCellEditing() {
        editing=false;
        popup.setVisible(false);
        super.cancelCellEditing();
    }
}
