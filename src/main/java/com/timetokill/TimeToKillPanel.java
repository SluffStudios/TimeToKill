package com.timetokill;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.PluginPanel;

public class TimeToKillPanel extends PluginPanel
{
    private final TimeToKillPlugin plugin;
    private final JComboBox<String> npcSelector = new JComboBox<>();
    private final JTextField search = new JTextField();
    private List<String> names = new ArrayList<>();
    private String selected;
    private boolean updating;
    private final JLabel current = new JLabel("00:00.0"), status = new JLabel("Waiting for combat");
    private final JLabel recent = new JLabel("--"), average = new JLabel("--"), hourly = new JLabel("--"), count = new JLabel("0");
    private final JLabel[] best = {new JLabel("--"), new JLabel("--"), new JLabel("--")};
    private final JButton[] removeBest = new JButton[3];
    private List<Integer> shownFastest = new ArrayList<>();
    private final DefaultListModel<String> historyModel = new DefaultListModel<>();
    private final JList<String> historyList = new JList<>(historyModel);
    private final JLabel legacyLabel = new JLabel();
    private List<Integer> shownHistory = new ArrayList<>();
    private String historyNpc;
    private long historyVersion;
    private final JCheckBox overlay = new JCheckBox("Show on-screen timer");
    public TimeToKillPanel(TimeToKillPlugin plugin)
    {
        this.plugin = plugin;
        setLayout(new BorderLayout());
        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBackground(ColorScheme.DARK_GRAY_COLOR);
        content.setBorder(new EmptyBorder(10,10,10,10));
        JLabel title = new JLabel("Time To Kill");
        title.setFont(title.getFont().deriveFont(Font.BOLD,20f));
        title.setForeground(Color.ORANGE);
        addItem(content,title); addItem(content,Box.createVerticalStrut(15));
        addItem(content,new JLabel("Search NPCs"));
        search.setMaximumSize(new Dimension(Integer.MAX_VALUE,28));
        addItem(content,search);
        search.getDocument().addDocumentListener(new DocumentListener()
        {
            public void insertUpdate(DocumentEvent e) { filter(); }
            public void removeUpdate(DocumentEvent e) { filter(); }
            public void changedUpdate(DocumentEvent e) { filter(); }
        });
        addItem(content,new JLabel("Selected NPC"));
        npcSelector.setMaximumSize(new Dimension(Integer.MAX_VALUE,30));
        npcSelector.addActionListener(e -> {
            if (!updating && npcSelector.getSelectedItem() != null)
            {
                selected = (String) npcSelector.getSelectedItem();
                plugin.selectNpc(selected);
            }
        });
        addItem(content,npcSelector); addItem(content,Box.createVerticalStrut(15));
        JPanel timer = card(); timer.setLayout(new BoxLayout(timer,BoxLayout.Y_AXIS));
        JLabel label = new JLabel("Current Kill"); label.setAlignmentX(CENTER_ALIGNMENT); timer.add(label);
        current.setFont(current.getFont().deriveFont(Font.BOLD,30f)); current.setForeground(Color.ORANGE);
        current.setAlignmentX(CENTER_ALIGNMENT); status.setAlignmentX(CENTER_ALIGNMENT);
        timer.add(current); timer.add(status); addItem(content,timer);
        addItem(content,Box.createVerticalStrut(12));
        JPanel stats = card(); stats.setLayout(new GridLayout(0,1,0,10));
        stats.add(row("Most recent kill",recent)); stats.add(row("Average kill time",average));
        stats.add(row("Kills per hour (est.)",hourly)); stats.add(row("Recorded kills",count)); addItem(content,stats);
        addItem(content,Box.createVerticalStrut(15)); addItem(content,new JLabel("Top 3 Fastest Kills"));
        JPanel records = card(); records.setLayout(new GridLayout(0,1,0,10));
        best[0].setForeground(new Color(255,215,0)); best[1].setForeground(Color.LIGHT_GRAY); best[2].setForeground(new Color(205,127,50));
        for (int i = 0; i < 3; i++)
        {
            final int rank = i;
            JButton remove = new JButton("×");
            remove.setMargin(new Insets(0, 4, 0, 4));
            remove.setToolTipText("Remove #" + (i + 1) + " kill time");
            remove.getAccessibleContext().setAccessibleName("Remove #" + (i + 1) + " kill time");
            remove.setEnabled(false);
            remove.addActionListener(e -> confirmRemoveBest(rank));
            removeBest[i] = remove;

            JPanel value = new JPanel(new BorderLayout(5, 0));
            value.setOpaque(false);
            value.add(best[i], BorderLayout.CENTER);
            value.add(remove, BorderLayout.EAST);

            JPanel record = new JPanel(new BorderLayout(5, 0));
            record.setOpaque(false);
            record.add(new JLabel(i == 0 ? "#1 Personal Best" : "#" + (i + 1)), BorderLayout.WEST);
            record.add(value, BorderLayout.EAST);
            records.add(record);
        }
        addItem(content,records); addItem(content,Box.createVerticalStrut(15));
        JToggleButton historyToggle = new JToggleButton("Kill History");
        JPanel historyCard = card(); historyCard.setLayout(new BoxLayout(historyCard, BoxLayout.Y_AXIS));
        historyList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JScrollPane historyScroll = new JScrollPane(historyList);
        historyScroll.setPreferredSize(new Dimension(160,150));
        historyScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE,150));
        historyCard.add(legacyLabel); historyCard.add(historyScroll);
        JButton delete = new JButton("Delete selected kill");
        delete.addActionListener(e -> {
            int row = historyList.getSelectedIndex();
            if (row < 0 || historyNpc == null) return;
            String npc = historyNpc; long version = historyVersion;
            int index = shownHistory.size()-1-row;
            String time = KillStatistics.formatTime(shownHistory.get(index));
            if (JOptionPane.showConfirmDialog(this, "Delete " + npc + " kill (" + time + ")?", "Delete kill", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION)
                plugin.deleteKill(npc,index,version);
        });
        historyCard.add(delete); historyCard.setVisible(false);
        historyToggle.addActionListener(e -> { historyCard.setVisible(historyToggle.isSelected()); revalidate(); });
        addItem(content,historyToggle); addItem(content,historyCard);
        overlay.setSelected(plugin.isOverlayEnabled()); overlay.addActionListener(e -> plugin.setOverlayEnabled(overlay.isSelected())); addItem(content,overlay);
        JButton reset = new JButton("Reset NPC Statistics");
        reset.addActionListener(e -> { String npc=(String)npcSelector.getSelectedItem(); if(npc!=null && JOptionPane.showConfirmDialog(this,"Reset all recorded statistics for "+npc+"?","Reset Statistics",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION) plugin.resetStatistics(npc); });
        addItem(content,reset); add(content,BorderLayout.NORTH);
    }
    private void confirmRemoveBest(int rank)
    {
        if (historyNpc == null || !Objects.equals(historyNpc, npcSelector.getSelectedItem())
                || rank < 0 || rank >= shownFastest.size())
        {
            return;
        }

        String npc = historyNpc;
        long version = historyVersion;
        String time = KillStatistics.formatTime(shownFastest.get(rank));
        if (JOptionPane.showConfirmDialog(this,
                "Remove " + npc + " #" + (rank + 1) + " time (" + time + ")?"
                        + "\nThis removes one recorded kill. Older unrecorded times cannot be recovered.",
                "Remove kill time", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION)
        {
            plugin.deleteFastestKill(npc, rank, version);
        }
    }

    private void addItem(JPanel p, Component c) {
        if (c instanceof JComponent) {
            ((JComponent) c).setAlignmentX(LEFT_ALIGNMENT);
        }
        p.add(c);
    }
    private JPanel card() { JPanel p=new JPanel(); p.setBackground(ColorScheme.DARKER_GRAY_COLOR); p.setBorder(new EmptyBorder(12,10,12,10)); return p; }
    private JPanel row(String label,JLabel value) { JPanel p=new JPanel(new BorderLayout(5,0)); p.setOpaque(false); p.add(new JLabel(label),BorderLayout.WEST); p.add(value,BorderLayout.EAST); return p; }
    private void filter()
    {
        boolean previous=updating; updating=true;
        try {
            String query=search.getText().trim().toLowerCase(Locale.ROOT);
            List<String> matches=new ArrayList<>();
            for(String name:names) if(name.toLowerCase(Locale.ROOT).contains(query)) matches.add(name);
            npcSelector.setModel(new DefaultComboBoxModel<>(matches.toArray(new String[0])));
            npcSelector.setSelectedItem(matches.contains(selected)?selected:null);
        } finally { updating=previous; }
    }
    public void updatePanel(List<String> npcNames,String selectedNpc,String activeNpc,int currentTicks,int kills,int last,double avg,double rate,List<Integer> fastest,boolean overlayEnabled,String invalidReason,List<Integer> history,int legacy,long version)
    {
        updating=true;
        try {
            if(!npcSelector.isPopupVisible() && (!names.equals(npcNames)||!Objects.equals(selected,selectedNpc))) { names=new ArrayList<>(npcNames); selected=selectedNpc; filter(); }
            current.setText(KillStatistics.formatTime(currentTicks)); status.setText(activeNpc==null?"Waiting for combat":"Fighting "+activeNpc);
            status.setForeground(activeNpc==null?Color.GRAY:new Color(100,210,120));
            current.setForeground(invalidReason == null ? Color.ORANGE : Color.RED);
            if (invalidReason != null) { current.setText("Ineligible"); status.setText(invalidReason); status.setForeground(Color.RED); }
            if (!Objects.equals(historyNpc,selectedNpc) || historyVersion != version || !shownHistory.equals(history)) {
                historyNpc=selectedNpc; historyVersion=version; shownHistory=new ArrayList<>(history);
                historyModel.clear();
                for(int i=history.size()-1;i>=0;i--) historyModel.addElement("#"+(legacy+i+1)+"  "+KillStatistics.formatTime(history.get(i)));
            }
            legacyLabel.setText(legacy > 0 ? legacy+" older kills (no history)" : "Recorded kill history");
            recent.setText(kills>0 && last>0?KillStatistics.formatTime(last):"--"); average.setText(kills>0?KillStatistics.formatTime(avg):"--"); hourly.setText(kills>0?String.format(Locale.ROOT,"%.1f",rate):"--"); count.setText(String.valueOf(kills));
            shownFastest = new ArrayList<>(fastest);
            for (int i = 0; i < 3; i++)
            {
                boolean hasTime = fastest.size() > i;
                best[i].setText(hasTime ? KillStatistics.formatTime(fastest.get(i)) : "--");
                removeBest[i].setEnabled(hasTime && selectedNpc != null);
            }
            overlay.setSelected(overlayEnabled);
        } finally { updating=false; }
    }
}
