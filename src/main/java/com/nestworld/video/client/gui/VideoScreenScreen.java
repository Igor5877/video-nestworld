package com.nestworld.video.client.gui;

import com.google.gson.Gson;
import com.nestworld.video.*;
import com.nestworld.video.block.*;
import com.nestworld.video.client.*;
import com.nestworld.video.client.WatchHistory;
import com.nestworld.video.integration.HikkaCatalogClient.Title;
import com.nestworld.video.network.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Release -> dub -> episode browser. Discovery and saved-library filtering are independent. */
public class VideoScreenScreen extends AbstractContainerScreen<VideoScreenMenu> {
    private static final int TEXT=Theme.TEXT, MUTED=Theme.MUTED, GOLD=Theme.ACCENT_TEXT;
    private static final AtomicInteger REQUESTS = new AtomicInteger();
    private enum View { SEARCH, LIBRARY, VOICES, EPISODES, SOURCES }
    /** The video of the row clicked last, and when: a quick second click on it plays it. */
    private String lastPressUrl=""; private long lastPressMs;
    /** {@code tile}: an episode's number, shown on its picture (or instead of it). */
    private record Row(String label, String hint, boolean enabled, Runnable action, String url, String poster, String meta, float ratio, String badge, String tile) {
        Row(String label, String hint, boolean enabled, Runnable action, String url, String poster, String meta, float ratio, String badge) { this(label, hint, enabled, action, url, poster, meta, ratio, badge, ""); }
        Row(String label, String hint, boolean enabled, Runnable action, String url, String poster, String meta, float ratio) { this(label, hint, enabled, action, url, poster, meta, ratio, ""); }
        Row(String label, String hint, boolean enabled, Runnable action) { this(label, hint, enabled, action, "", "", "", -1f); }
        Row(String label, String hint, boolean enabled, Runnable action, String url) { this(label, hint, enabled, action, url, "", "", -1f); }
        Row(String label, String hint, boolean enabled, Runnable action, String url, String poster, String meta) { this(label, hint, enabled, action, url, poster, meta, -1f); }
    }
    private View view=View.SEARCH, origin=View.SEARCH;
    /** The home tab: "continue watching" cards above the grid, and where its two section titles go. */
    private final List<Row> continueRows=new ArrayList<>();
    /** On the home tab everything under the search row scrolls: these are offsets in that content, above the grid ({@code headerH}). */
    private int continueTitleY=-1, gridTitleY=-1, headerH;
    private final List<CardButton> continueCards=new ArrayList<>();
    private boolean construction, loading;
    /** The "Доступ" tab: shown with {@code construction} set, so the browser's mouse and key handling stays off. */
    private boolean accessTab;
    private EditBox trustBox;
    private String trustName="", accessSignature="";
    private String query="", libraryQuery="", status="Введи частину назви українською або англійською.";
    private String voice="", episode="";
    private int viewerCount=-1;
    private List<String> viewerNames=List.of();
    /** {@code page}: where the list is scrolled to, in pixels (the target of the scroll animation); searchPage keeps it for the search tab. */
    private int page, visibleRows=1, requestId, ticks, searchPage;
    /** The list scrolls smoothly: a pool of widgets is moved and refilled; {@code scrollShown} eases towards {@code page}. */
    private double scrollShown;
    private long lastFrame;
    private int gridTop, gridColumns=1, pitchY=24, itemH=20;
    private int[] poolItem=new int[0], assigned=new int[0];
    private Category selected;
    private List<Title> results=List.of();
    private final List<Row> rows=new ArrayList<>();
    private final List<Button> entries=new ArrayList<>();
    private final AnimePoster poster=new AnimePoster();
    private EditBox search;
    private ScreenLayout preview;
    private Button assemble,play,pause,stop,skipBack,skipForward,skipIntro,searchButton,qualityButton,sortButton,favButton,favToggle;
    private CinemaSlider volumeSlider;
    private Button protectButton,releaseButton;
    /** Recommendations shown on the search tab while nothing was searched; the last answer per section survives closing the menu. */
    private static final Map<String,List<Title>> RECOMMENDED=new HashMap<>();
    private static final Map<String,Long> RECOMMENDED_AT=new HashMap<>();
    private static final String[][] SECTIONS={{"ongoing","Виходять"},{"top","Топ"},{"new","Новинки"}};
    private static String recommendedMode="ongoing";
    /** The home tab lists the seasons and films of this release (the "Сезони" button), not recommendations or a search. */
    private static String seasonsOf;
    private boolean recommendationsShown, wantRecommended;
    private enum Sort { RECENT("Останні"), AZ("А–Я"), UNWATCHED("Не дивився"); final String label; Sort(String label) { this.label=label; } }
    /** Library filters survive closing the menu. */
    private static Sort sort=Sort.RECENT;
    private static boolean favoritesOnly;
    private static final int INTRO_SKIP_MS=85_000;
    /** Browser position survives closing the menu, so the episode list can be reopened in one click. */
    private record Saved(View view, View origin, Category selected, String voice, String episode, List<Title> results,
                         String query, String libraryQuery, int page, int searchPage) {}
    private static Saved saved;
    public VideoScreenScreen(VideoScreenMenu menu, Inventory inventory, Component title) {
        super(menu,inventory,title);
        if(saved!=null) {
            view=saved.view; origin=saved.origin; selected=saved.selected; voice=saved.voice; episode=saved.episode;
            results=saved.results; query=saved.query; libraryQuery=saved.libraryQuery; page=saved.page; searchPage=saved.searchPage;
            if(detail() && selected==null) view=origin=View.SEARCH;
            status=detail() ? "" : results.isEmpty() ? status : "Вибери аніме та сезон зі списку.";
        } else restoreFromPlaying();
    }
    /** First open: jump to the episode list of whatever the screen is currently playing, if it is in the library. */
    private void restoreFromPlaying() {
        var root=menu.getBlockEntity()==null ? null : menu.getBlockEntity().controller();
        if(root==null || root.getCurrentVideoUrl().isBlank()) return;
        for(Category c:categories()) {
            if(c.getVideos()==null) continue;
            for(Video v:c.getVideos()) if(v!=null && root.getCurrentVideoUrl().equals(v.getUrl())) {
                selected=c; origin=View.LIBRARY; voice=v.getDub(); view=View.EPISODES; status=""; return;
            }
        }
    }
    private Component tr(String key,Object... args) { return Component.translatable("gui.nestworldvideo."+key,args); }
    /** The screen's owner, an operator or a player with nestworldvideo.control: always in control, may change the access. */
    private boolean managesScreen() {
        var root=screen();
        if(root==null || minecraft==null || minecraft.player==null) return false;
        return minecraft.player.getUUID().equals(root.getScreenOwner()) || ClientData.isControlAllowed() || minecraft.player.hasPermissions(2);
    }
    /** The screen's access setting keeps this player out (only the owner, or the owner and a list they are not on). */
    private boolean noAccess() {
        var root=screen();
        if(root==null || minecraft==null || minecraft.player==null || root.getScreenOwner()==null || managesScreen()) return false;
        return root.getAccess()==com.nestworld.video.session.ScreenAccess.OWNER
                || root.getAccess()==com.nestworld.video.session.ScreenAccess.LIST && !root.isTrusted(minecraft.player.getUUID());
    }
    /** No access to the screen, or session protection: another online player started this video, so its controls are theirs. */
    private boolean lockedForMe() {
        var root=screen();
        if(noAccess()) return true;
        if(root==null || minecraft==null || minecraft.player==null || !root.isSessionProtection() || managesScreen()) return false;
        var owner=root.getSessionOwner();
        if(owner==null || owner.equals(minecraft.player.getUUID()) || root.isStopped() || root.getCurrentVideoUrl().isBlank()) return false;
        var connection=minecraft.getConnection();
        return connection!=null && connection.getPlayerInfo(owner)!=null;
    }
    private boolean guard() {
        if(!lockedForMe()) return false;
        var root=screen();
        if(noAccess()) {
            String owner=root.getScreenOwnerName().isBlank()?"власник":root.getScreenOwnerName();
            status=root.getAccess()==com.nestworld.video.session.ScreenAccess.LIST
                    ? "Цим екраном керують лише "+owner+" і гравці з його списку." : "Цим екраном керує лише "+owner+".";
            if(minecraft.player!=null) minecraft.player.displayClientMessage(Component.literal(status),true);
            return true;
        }
        String name=root.getSessionOwnerName().isBlank()?"інший гравець":root.getSessionOwnerName();
        status="Сеанс зараз веде "+name+": керувати може лише він.";
        if(minecraft.player!=null) minecraft.player.displayClientMessage(Component.literal(status),true);
        return true;
    }
    private void send(String action) {
        if(("play".equals(action) || "pause".equals(action) || "stop".equals(action)) && guard()) return;
        var root=screen();
        if(("pause".equals(action) || "stop".equals(action)) && root!=null) {
            long mediaTime=ClientVideoManager.getInstance().getPlaybackTime(root.getBlockPos());
            // The server validates that the packet's block entity matches the
            // menu's block entity. A menu opened on a child tile still controls
            // its master, so target the clicked/menu tile here and let the
            // server resolve its controller just like play/stop do.
            Networking.INSTANCE.sendToServer(new PacketControlVideo(menu.getBlockEntity().getBlockPos(),action,mediaTime));
            return;
        }
        Networking.INSTANCE.sendToServer(new PacketControlVideo(menu.getBlockEntity().getBlockPos(),action));
    }
    private Button button(Component label,int x,int y,int w,Button.OnPress action) {
        return addRenderableWidget(new CinemaButton(label,leftPos+x,topPos+y,w,action));
    }
    private Button button(String label,int x,int y,int w,Button.OnPress action) { return button(Component.literal(label),x,y,w,action); }
    /** Shows the button as a pixel icon; its text stays as the button's name. {@code iconOnly} keeps the text hidden. */
    private Button iconButton(Button button,String[] icon) { var b=(CinemaButton)button; b.icon=icon; b.iconOnly=true; return button; }
    private void star(Button button,boolean on) { var b=(CinemaButton)iconButton(button,Icons.STAR); b.iconOutline=!on; button.setMessage(Component.literal(on?"★":"☆")); }
    private VideoScreenBlockEntity screen() { return menu.getBlockEntity()==null ? null : menu.getBlockEntity().controller(); }
    // Layout: a header, the sidebar on the left, the content panel, an info panel on the right (release pages on a wide
    // window) and the player bar along the bottom. Everything is relative to leftPos/topPos.
    private static final int HEAD=26, PAD=6;
    /** A low window: the sections move into the header as icons and the player bar loses its state row. */
    private boolean compact() { return imageHeight<300; }
    private int bar() { return compact()?46:64; }
    private int sideW() { return compact()?0:imageWidth>=560?114:26; }
    private int rightW() { return !construction && detail() && imageWidth>=600 ? 150 : 0; }
    private int panelTop() { return HEAD+6; }
    private int panelBottom() { return imageHeight-8-bar()-6; }
    private int barTop() { return imageHeight-8-bar(); }
    /** The content area inside the middle panel. */
    private int cx() { return 8+(sideW()>0?sideW()+6:0)+PAD; }
    private int cr() { return imageWidth-8-(rightW()>0?rightW()+6:0)-PAD; }
    private int cw() { return cr()-cx(); }
    private int cy0() { return panelTop()+PAD; }
    private int cy1() { return panelBottom()-PAD; }
    /** The search tab has its section buttons under the search field, so its list starts lower. */
    private int listTop() { return cy0()+(!detail() && view==View.SEARCH ? 50 : 38); }
    private int listBottom() { return cy1(); }
    /** Without the right panel the release poster gets a column of its own; the list and the quick action sit around it. */
    private int rawPosterWidth() { return Math.max(56,Math.min(92,cw()/5)); }
    /** On a short window the poster column would be a sliver: drop it and give the list the whole width. */
    private int posterWidth() { return detail() && rightW()==0 && Math.min(rawPosterWidth()*3/2,listBottom()-listTop()-below())>=48 ? rawPosterWidth() : 0; }
    private int posterHeight() { return Math.min(posterWidth()*3/2,listBottom()-listTop()-below()); }
    /** Room kept under the poster for the "Дивитись" button, plus "Продовжити" when this release has progress. */
    private int below() { return resume!=null ? 52 : 28; }
    private record ResumePoint(Video video,long position,String label) {}
    private ResumePoint resume;
    /** Where this release left off: the half-watched episode, or the one after the last finished episode. */
    private ResumePoint resumePoint() {
        if(selected==null || selected.getVideos()==null) return null;
        var entry=WatchHistory.latest(selected);
        if(entry==null) return null;
        Video current=null;
        for(Video v:selected.getVideos())
            if(v!=null && playable(v) && v.getDub().equals(entry.dub) && v.getEpisode().equals(entry.episode)) { current=v; break; }
        if(current==null) return null;
        if(entry.watched) {
            Video next=NextEpisode.find(selected.getVideos(),current.getUrl());
            return next==null ? null : new ResumePoint(next,0,"Серія "+(next.getEpisode().isBlank()?next.getTitle():next.getEpisode()));
        }
        long position=entry.position>=WatchHistory.MIN_RESUME_MS ? entry.position : 0;
        return new ResumePoint(current,position,"Серія "+(current.getEpisode().isBlank()?current.getTitle():current.getEpisode())
                +(position>0?" · "+formatTime(position):""));
    }
    private int listLeft() { return detail() && posterWidth()>0 ? cx()+posterWidth()+8 : cx(); }
    private boolean detail() { return view==View.VOICES || view==View.EPISODES || view==View.SOURCES; }
    @Override protected void init() {
        imageWidth=Math.min(660,width-12); imageHeight=Math.min(420,height-12);
        super.init();
        if(menu.getBlockEntity()==null) { onClose(); return; }
        resume=detail() ? resumePoint() : null;
        entries.clear(); focusItem=-1; search=null; trustBox=null; searchButton=null; protectButton=null; releaseButton=null; qualityButton=null; sortButton=null; favButton=null; favToggle=null; volumeSlider=null; skipIntro=null;
        play=pause=stop=skipBack=skipForward=null;
        iconButton(button("×",imageWidth-28,4,20,b->onClose()),Icons.CLOSE).setTooltip(Tooltip.create(tr("close")));
        initSidebar();
        if(construction && accessTab) initAccess(); else if(construction) initConstruction(); else initBrowser();
        initPlayer();
        updateControls();
    }
    /** The sections of the menu; on a narrow window only their icons, with the name as a tooltip. */
    private int headerNavEnd() { return 29+font.width("NestWorld · Кінотеатр")+12+6*22; }
    private void initSidebar() {
        boolean wide=sideW()>26;
        int x=11, w=sideW()-6, y=panelTop()+5;
        if(compact()) {   // the same six buttons as icons in the header, in one row
            View tabView=detail() ? origin : view;
            int hx=29+font.width("NestWorld · Кінотеатр")+12;
            nav(Icons.HOME,"Головна",hx,3,20,false,!construction && tabView==View.SEARCH,b->goHome());
            nav(Icons.LIBRARY,"Бібліотека",hx+22,3,20,false,!construction && tabView==View.LIBRARY && !favoritesOnly,b->{favoritesOnly=false;switchView(View.LIBRARY);});
            nav(Icons.HEART,"Улюблене",hx+44,3,20,false,!construction && tabView==View.LIBRARY && favoritesOnly,b->{favoritesOnly=true;switchView(View.LIBRARY);});
            nav(Icons.SCREEN,tr("screen").getString(),hx+66,3,20,false,construction && !accessTab,b->{construction=true; accessTab=false; rebuildWidgets();});
            nav(Icons.LOCK,"Доступ",hx+88,3,20,false,construction && accessTab,b->{construction=true; accessTab=true; rebuildWidgets();});
            nav(Icons.GEAR,"Налаштування",hx+110,3,20,false,false,b->minecraft.setScreen(new NestworldSettingsScreen(this)));
            return;
        }
        View tabView=detail() ? origin : view;
        nav(Icons.HOME,"Головна",x,y,w,wide,!construction && tabView==View.SEARCH,b->goHome())
                .setTooltip(Tooltip.create(Component.literal("Головна: пошук і рекомендації AniUA\nСерії: AniUA. Резерв: Mikai — https://mikai.me. Озвучення належать зазначеним командам.")));
        nav(Icons.LIBRARY,"Бібліотека",x,y+22,w,wide,!construction && tabView==View.LIBRARY && !favoritesOnly,b->{favoritesOnly=false;switchView(View.LIBRARY);});
        nav(Icons.HEART,"Улюблене",x,y+44,w,wide,!construction && tabView==View.LIBRARY && favoritesOnly,b->{favoritesOnly=true;switchView(View.LIBRARY);});
        nav(Icons.SCREEN,tr("screen").getString(),x,y+74,w,wide,construction && !accessTab,b->{construction=true; accessTab=false; rebuildWidgets();});
        nav(Icons.LOCK,"Доступ",x,y+96,w,wide,construction && accessTab,b->{construction=true; accessTab=true; rebuildWidgets();});
        nav(Icons.GEAR,"Налаштування",x,panelBottom()-25,w,wide,false,b->minecraft.setScreen(new NestworldSettingsScreen(this)))
                .setTooltip(Tooltip.create(Component.literal("Налаштування відео мода: декодер, якість, звук")));
    }
    private Button nav(String[] icon,String label,int x,int y,int w,boolean wide,boolean selected,Button.OnPress action) {
        var b=(CinemaButton)button(label,x,y,w,action);
        b.nav=true; b.selected=selected; b.centered=!wide; b.icon=icon; b.iconOnly=!wide;
        if(!wide) b.setTooltip(Tooltip.create(Component.literal(label)));
        return b;
    }
    /** The "Головна" entry: from a list of seasons back to the recommendations (a search result stays). */
    private void goHome() {
        if(seasonsOf!=null) { seasonsOf=null; results=List.of(); }
        switchView(View.SEARCH);
    }
    private void switchView(View next) {
        construction=false; accessTab=false; view=next; page=0; status=next==View.SEARCH ?
                (results.isEmpty() ? "Введи частину назви українською або англійською." : "Вибери аніме та сезон зі списку.") : "Збережені аніме та відео";
        rebuildWidgets();
    }
    private List<Category> categories() {
        var config=ClientData.getVideoConfig();
        return config==null || config.getCategories()==null ? List.of() : config.getCategories().stream().filter(Objects::nonNull).toList();
    }
    private List<Video> videos() {
        return selected==null || selected.getVideos()==null ? List.of() :
                selected.getVideos().stream().filter(v->v!=null && v.getTitle()!=null).sorted(CatalogueOrder.EPISODES).toList();
    }
    private void initBrowser() {
        int X=cx(), R=cr(), Y=cy0();
        if (!detail()) {
            boolean remote=view==View.SEARCH;
            int tools=remote ? 60 : 106+4+22+4;
            search=new CinemaEditBox(font,leftPos+X,topPos+Y,R-X-tools,20,Component.literal("Пошук"));
            search.setMaxLength(120); search.setHint(Component.literal(remote ? "Знайти аніме…" : "Пошук у бібліотеці…"));
            search.setValue(remote ? query : libraryQuery);
            search.setResponder(value->{ if(remote) query=value; else {libraryQuery=value;page=0;refreshEntries();} });
            addRenderableWidget(search);
            if(remote) {
                searchButton=button("Знайти",R-56,Y,56,b->requestSearch());
                ((CinemaButton)searchButton).primary=true; ((CinemaButton)searchButton).centered=true;
                int chipW=60;
                for(int i=0;i<SECTIONS.length;i++) {
                    final String mode=SECTIONS[i][0];
                    var chip=button(SECTIONS[i][1],R-(SECTIONS.length-i)*(chipW+4)+4,Y+23,chipW,b->showRecommended(mode));
                    ((CinemaButton)chip).selected=recommendationsShown && recommendedMode.equals(mode);
                    ((CinemaButton)chip).centered=true;
                    chip.setTooltip(Tooltip.create(Component.literal(switch(mode) {
                        case "ongoing" -> "Аніме, що виходять зараз, за оцінкою";
                        case "top" -> "Найвище оцінені аніме за весь час";
                        default -> "Популярне за цей і минулий рік";
                    }+"\nБез 18+. Можливо, не всі є у відеохостингу.")));
                }
                var dice=button("Випадкове",R-SECTIONS.length*(chipW+4)-94,Y+23,94,b->randomAnime());
                ((CinemaButton)dice).icon=Icons.DICE; ((CinemaButton)dice).centered=true; dice.active=!loading && !rolling;
                dice.setTooltip(Tooltip.create(Component.literal("Відкрити випадкове аніме з українською озвучкою")));
                if(results.isEmpty() && query.isBlank() && !loading && !recommendationsShown && seasonsOf==null) wantRecommended=true;
            }
            else {
                sortButton=button("",R-22-4-106,Y,106,b->{
                    sort=Sort.values()[(sort.ordinal()+1)%Sort.values().length]; page=0; sortButton.setMessage(Component.literal("Сорт.: "+sort.label)); refreshEntries();
                });
                sortButton.setMessage(Component.literal("Сорт.: "+sort.label));
                sortButton.setTooltip(Tooltip.create(Component.literal("Порядок бібліотеки: останні переглянуті / за абеткою / ще не дивився")));
                favButton=button("",R-22,Y,22,b->{
                    favoritesOnly=!favoritesOnly; page=0; rebuildWidgets();
                });
                star(favButton,favoritesOnly);
                favButton.setTooltip(Tooltip.create(Component.literal("Показати лише вибране")));
            }
        } else {
            ((CinemaButton)button("Назад",X,Y,64,b->back())).icon=Icons.BACK;
            boolean anime=selected.getName()!=null && selected.getName().startsWith("AniUA:");
            favToggle=button(WatchHistory.isFavorite(selected)?"★":"☆",R-22,Y,22,b->{
                WatchHistory.toggleFavorite(selected); star(favToggle,WatchHistory.isFavorite(selected));
            });
            star(favToggle,WatchHistory.isFavorite(selected));
            favToggle.setTooltip(Tooltip.create(Component.literal("Додати до вибраного або прибрати")));
            if(anime) iconButton(button("Оновити",R-22-4-22,Y,22,b->{
                if(loading) return;
                status="Оновлюю посилання на відео…";
                request("refresh",selected.getName().substring("AniUA:".length()).trim());
            }),Icons.REFRESH).setTooltip(Tooltip.create(Component.literal("Оновити посилання серій з AniUA (якщо джерело повернуло HTTP 403)")));
            button(Component.literal(selected.getDisplayTitle()),X+68,Y,R-X-68-26-(anime?68+26:0),b->{
                view=View.VOICES;page=0;rebuildWidgets();
            }).setTooltip(Tooltip.create(Component.literal(selected.getDisplayTitle()+"\n"+selected.getSeason())));
            if(anime) button("Сезони",R-22-4-22-4-64,Y,64,b->{
                if(loading) return;
                String slug=selected.getName().substring(6).trim();
                seasonsOf="Сезони та фільми · "+selected.getDisplayTitle();
                view=View.SEARCH;page=0;results=List.of();recommendationsShown=false;status="Завантажую сезони та пов’язані фільми…";
                request("seasons",slug); rebuildWidgets();
            }).setTooltip(Tooltip.create(Component.literal("Усі сезони та пов’язані фільми")));
            poster.load(selected.getPoster());
            int ax, aw, ay;
            if(rightW()>0) { ax=imageWidth-8-rightW()+8; aw=rightW()-16; ay=panelBottom()-8-(resume!=null?44:20); }
            else { ax=X; aw=Math.max(posterHeight()*2/3,76); ay=listTop()+posterHeight()+6; }
            if(rightW()>0 || posterWidth()>0) {
                var watch=button("Дивитись",ax,ay,aw,b->playFromStart()); ((CinemaButton)watch).icon=Icons.PLAY;
                ((CinemaButton)watch).primary=true; ((CinemaButton)watch).centered=true;
                watch.active=bestStart()!=null;
                watch.setTooltip(Tooltip.create(Component.literal("Почати з першої доступної серії в найкращій озвучці")));
                if(resume!=null) {
                    var again=button("Продовжити",ax,ay+24,aw,b->resume(selected,resume.video(),resume.position())); ((CinemaButton)again).icon=Icons.PLAY;
                    ((CinemaButton)again).centered=true; ((CinemaButton)again).selected=true;
                    again.setTooltip(Tooltip.create(Component.literal("Продовжити: "+resume.label())));
                    ((CinemaButton)watch).primary=false;
                    ((CinemaButton)again).primary=true;
                }
            }
        }
        boolean cards=!detail(), voiceCards=view==View.VOICES, episodeCards=view==View.EPISODES && !voice.isEmpty();
        int columns=cards || view==View.EPISODES ? 2 : 1;
        int start=listTop(), available=listBottom()-start;
        continueTitleY=gridTitleY=-1; headerH=0; continueCards.clear();
        if(view==View.SEARCH) {   // home: under the search row the whole page scrolls: "Продовжити перегляд", the grid's title, the grid
            buildContinue();
            start=Y+47; available=listBottom()-start-15;   // below the row of section buttons, which stays put
            int content=0;
            if(seasonsOf==null && (recommendationsShown || results.isEmpty()) && !continueRows.isEmpty()) {
                continueTitleY=0;
                int slots=Math.max(1,Math.min(3,(R-X+8)/228)), n=Math.min(slots,continueRows.size()), w=(R-X-(slots-1)*8)/slots;
                for(int i=0;i<n;i++) {
                    Row row=continueRows.get(i);
                    var card=addRenderableWidget(new CardButton(leftPos+X+i*(w+8),topPos+start+15,w,60,b->row.action().run()));
                    card.wideThumb=true;
                    card.set(row.label(),row.meta(),row.poster(),row.ratio());
                    card.setTooltip(Tooltip.create(Component.literal(row.hint())));
                    continueCards.add(card);
                }
                content=15+60+10;
            }
            gridTitleY=content; headerH=content+15;
        }
        // Grid of posters: about 90 px wide tiles, about two rows in view; the rest is reached by scrolling.
        int tileCols=Math.max(2,Math.min(6,(R-X+8)/118)), tileW=(R-X-(tileCols-1)*8)/tileCols;
        int ideal=Math.round(tileW*0.62f)+38, tileRows=Math.max(1,Math.round((available+8)/(float)(ideal+8)));
        int tileH=Math.min(Math.round(ideal*1.1f),(available-(tileRows-1)*8)/tileRows);
        if(cards) { columns=tileCols; itemH=tileH; pitchY=tileH+8; }
        else if(voiceCards) { itemH=40; pitchY=44; }
        else if(episodeCards) { itemH=48; pitchY=54; }
        else { itemH=20; pitchY=24; }
        gridTop=start; gridColumns=columns;
        int gap=cards?8:6, left=listLeft(), rowWidth=(R-left-(columns-1)*gap)/columns;
        // The pool: every line that can be at least partly in view, plus one.
        int lines=(listBottom()-start)/pitchY+2;
        visibleRows=Math.max(1,available/pitchY)*columns;
        poolItem=new int[lines*columns]; assigned=new int[lines*columns];
        java.util.Arrays.fill(assigned,-1);
        for(int i=0;i<lines*columns;i++) {
            final int index=i;
            Button.OnPress press=b->{
                int n=poolItem[index];
                if(n<0 || n>=rows.size() || !rows.get(n).enabled()) return;
                Row row=rows.get(n);
                // A second click on the same video right away plays it, instead of selecting it and pressing Play.
                long now=net.minecraft.Util.getMillis();
                boolean twice=!row.url().isEmpty() && row.url().equals(lastPressUrl) && now-lastPressMs<450;
                lastPressUrl=twice?"":row.url(); lastPressMs=now;
                row.action().run();
                if(twice) send("play");
            };
            int x=left+(i%columns)*(rowWidth+gap), y=start+(i/columns)*pitchY;
            if(episodeCards) {
                var card=addRenderableWidget(new CardButton(leftPos+x,topPos+y,rowWidth,itemH,press));
                card.wideThumb=true;
                entries.add(card);
            } else if(voiceCards) {
                var card=addRenderableWidget(new CardButton(leftPos+x,topPos+y,rowWidth,itemH,press));
                card.compact=true; card.logo=true;
                entries.add(card);
            } else if(cards) {
                var tile=addRenderableWidget(new CardButton(leftPos+x,topPos+y,rowWidth,itemH,press));
                tile.tileMode=true;
                entries.add(tile);
            } else entries.add(button("",x,y,rowWidth,press));
        }
        refreshEntries();
    }
    /** The key the player gave this action in Controls → Nestworld Video, for the buttons' tooltips. */
    private static String keyName(net.minecraft.client.KeyMapping key) {
        return key.isUnbound() ? "не призначено" : key.getTranslatedKeyMessage().getString();
    }
    private static String keyHint(net.minecraft.client.KeyMapping key) {
        return key.isUnbound() ? "Клавіша: не призначена (Налаштування → Керування → Nestworld Video)" : "Клавіша: "+keyName(key);
    }
    /** The player bar along the bottom, on every tab: transport on the left, seeking, and the local volume on the right. */
    private void initPlayer() {
        int x=14, y=barTop()+(compact()?23:40), inner=imageWidth-28;
        int sliderW=64, seekW=30, introW=58;
        int bw=Math.max(24,Math.min(96,(inner-sliderW-12-seekW*2-introW-8-8-12)/3));
        boolean wide=bw>=74;
        play=button(tr("play"),x,y,bw,b->send("play"));
        pause=button(tr("pause"),x+bw+4,y,bw,b->send("pause"));
        stop=button(tr("stop"),x+(bw+4)*2,y,bw,b->send("stop"));
        ((CinemaButton)play).icon=Icons.PLAY; ((CinemaButton)pause).icon=Icons.PAUSE; ((CinemaButton)stop).icon=Icons.STOP;
        for(var b:new Button[]{play,pause,stop}) ((CinemaButton)b).iconOnly=!wide;
        play.setTooltip(Tooltip.create(Component.literal(tr("play").getString()+"\n"+keyHint(Keybindings.PLAY_PAUSE_KEY)+"\nУ меню: Пробіл або K")));
        pause.setTooltip(Tooltip.create(Component.literal(tr("pause").getString()+"\n"+keyHint(Keybindings.PLAY_PAUSE_KEY)+"\nУ меню: Пробіл або K")));
        stop.setTooltip(Tooltip.create(tr("stop")));
        ((CinemaButton)play).primary=true; ((CinemaButton)play).centered=true;
        ((CinemaButton)pause).centered=true; ((CinemaButton)stop).centered=true;
        int sx=x+(bw+4)*3+8;
        skipBack=button("−10",sx,y,seekW,b->seek(-10_000));
        skipForward=button("+10",sx+seekW+4,y,seekW,b->seek(10_000));
        skipIntro=button("Заставка",sx+(seekW+4)*2,y,introW,b->seek(INTRO_SKIP_MS));
        ((CinemaButton)skipBack).centered=true; ((CinemaButton)skipForward).centered=true; ((CinemaButton)skipIntro).centered=true;
        int qw=font.width("Якість: 1080p")+14;
        if(sx+(seekW+4)*2+introW+8+qw+8<=imageWidth-14-sliderW) {
            qualityButton=button(qualityLabel(),imageWidth-14-sliderW-8-qw,y,qw,b->cycleQuality());
            ((CinemaButton)qualityButton).centered=true;
            qualityButton.setTooltip(Tooltip.create(Component.literal("Максимальна якість відео (HLS). Потік перезапуститься.")));
        }
        volumeSlider=addRenderableWidget(new CinemaSlider(leftPos+imageWidth-14-sliderW,topPos+y,sliderW,200,100,
                ()->{ var d=display(); return d==null?0:d.getVolume(); },v->{ var d=display(); if(d!=null) d.setVolume(v); }));
        skipBack.setTooltip(Tooltip.create(Component.literal("Перемотати назад на 10 секунд\n"+keyHint(Keybindings.SEEK_BACK_KEY)+"\nУ меню: J")));
        skipForward.setTooltip(Tooltip.create(Component.literal("Перемотати вперед на 10 секунд\n"+keyHint(Keybindings.SEEK_FORWARD_KEY)+"\nУ меню: L")));
        skipIntro.setTooltip(Tooltip.create(Component.literal("Пропустити заставку: +85 секунд\n"+keyHint(Keybindings.SKIP_INTRO_KEY))));
        volumeSlider.setTooltip(Tooltip.create(Component.literal(tr("local_volume").getString()+"\nТихіше — "+keyName(Keybindings.VOLUME_DOWN_KEY)
                +", гучніше — "+keyName(Keybindings.VOLUME_UP_KEY)+"\nУ меню: − / +, M — без звуку")));
    }
    private void back() {
        if(view==View.SOURCES) view=View.EPISODES;
        else if(view==View.EPISODES && videos().stream().anyMatch(v->!v.getEpisode().isBlank())) view=View.VOICES;
        else {view=origin;page=origin==View.SEARCH ? searchPage : 0;rebuildWidgets();return;}
        page=0;rebuildWidgets();
    }
    private void open(Category category) { open(category, true); }
    private void openLoaded(Category category) { open(category, false); }
    private void open(Category category, boolean refreshStale) {
        selected=category; voice=""; page=0;
        view=videos().stream().anyMatch(v->!v.getEpisode().isBlank()) ? View.VOICES : View.EPISODES;
        if(openForTeam!=null && view==View.VOICES) {   // opened from a team's list: that team's episodes straight away
            var team=openForTeam;
            String dub=null;
            for(Video v:videos()) {
                if(v.getDub()==null || !playable(v) || TeamLogos.match(List.of(team),v.getDub())==null) continue;
                if(dub==null || TeamLogos.isSub(dub) && !TeamLogos.isSub(v.getDub())) dub=v.getDub();
            }
            if(dub!=null) { voice=dub; view=View.EPISODES; }
        }
        openForTeam=null;
        boolean stale = refreshStale && category.getName() != null && category.getName().startsWith("AniUA:")
                && videos().stream().anyMatch(v -> v.getUrl() == null || v.getUrl().isBlank());
        status=stale ? "Оновлюю посилання на відео…" : "";
        rebuildWidgets();
        if (stale) request("load", category.getName().substring("AniUA:".length()).trim());
    }
    private void showRecommended(String mode) {
        recommendedMode=mode; recommendationsShown=true; seasonsOf=null;
        var cached=RECOMMENDED.get(mode);
        if(cached!=null && net.minecraft.Util.getMillis()-RECOMMENDED_AT.getOrDefault(mode,0L)>15*60_000L) cached=null;   // new titles appear without a restart
        if(cached!=null) { results=cached; page=0; status=""; rebuildWidgets(); return; }
        if(loading) return;
        results=List.of(); page=0; status="Завантажую рекомендації…";
        request("popular",mode);
    }
    private void requestSearch() {
        if(loading) return;
        if(query.trim().length()<2) {status="Введи хоча б 2 символи.";return;}
        recommendationsShown=false; seasonsOf=null; results=List.of();page=0;status="Шукаю «"+query.trim()+"»…";
        request("search",query.trim());
    }
    private void request(String action,String input) {
        loading=true; requestId=REQUESTS.incrementAndGet();
        Networking.INSTANCE.sendToServer(new PacketBrowseRequest(menu.containerId,requestId,action,input));
        refreshEntries();
    }
    public void acceptBrowse(PacketBrowseResult result) {
        if(result.menuId()!=menu.containerId || result.requestId()!=requestId) return;
        loading=false;
        if(result.error()) {
            status=result.body();refreshEntries();
            com.mojang.logging.LogUtils.getLogger().warn("Nestworld Video browse {} failed: {}",result.action(),status);
            if(minecraft!=null && minecraft.player!=null) minecraft.player.displayClientMessage(Component.literal(status),true);   // seen even when the list hides the line
            return;
        }
        try {
            if(result.action().equals("popular")) {
                var list=Arrays.asList(new Gson().fromJson(result.body(),Title[].class));
                RECOMMENDED.put(recommendedMode,list); RECOMMENDED_AT.put(recommendedMode,net.minecraft.Util.getMillis());
                results=list; if(view==View.SEARCH) page=0;
                status=list.isEmpty() ? "Рекомендацій поки немає. Скористайся пошуком." : "";
                rebuildWidgets(); return;
            } else if(result.action().equals("search") || result.action().equals("seasons")) {
                results=Arrays.asList(new Gson().fromJson(result.body(),Title[].class));
                if(view==View.SEARCH) page=0;
                status=results.isEmpty() ? "Нічого не знайдено. Спробуй коротшу або іншу назву." :
                        "Вибери аніме та сезон"+(results.size()==50 ? ". Перші 50 збігів; уточни назву." : ".");
            } else if(result.action().equals("load") || result.action().equals("refresh")) {
                boolean refreshed=result.action().equals("refresh");
                openLoaded(new Gson().fromJson(result.body(),Category.class));
                if(refreshed) status="Посилання оновлено. Обери серію знову.";
                return;
            }
            refreshEntries();
        } catch(Exception e) {status="Не вдалося прочитати відповідь. Повтори пошук.";refreshEntries();}
    }

    public void acceptViewerInfo(net.minecraft.core.BlockPos pos, int count, List<String> names) {
        var root=screen();
        if(root==null || !root.getBlockPos().equals(pos)) return;
        viewerCount=Math.max(0,count);
        viewerNames=names==null?List.of():List.copyOf(names);
    }
    private void buildRows() {
        rows.clear();
        switch(view) {
            case SEARCH -> {
                for(Title title:results) rows.add(new Row(title.title(),title.title()+"\n"+title.seasonLabel(),!loading,()->{
                    origin=View.SEARCH; searchPage=page; status="Завантажую серії: "+title.title()+"…";
                    openForTeam=seasonsOf!=null && seasonsOf.equals(teamListLabel) ? teamListTeam : null;
                    request("load",title.slug());
                },"",title.poster(),metaOf(title),-1f,seasonsOf!=null && !seasonsOf.equals(teamListLabel) ? availability(title.slug()) : ""));
            }
            case LIBRARY -> {
                var all=new ArrayList<Category>();
                for(Category c:categories()) {
                    if(!CatalogueOrder.matches(c.getDisplayTitle(),libraryQuery)) continue;
                    if(favoritesOnly && !WatchHistory.isFavorite(c)) continue;
                    if(sort==Sort.UNWATCHED && WatchHistory.touched(c)) continue;
                    all.add(c);
                }
                if(sort==Sort.AZ) { var collator=java.text.Collator.getInstance(Locale.forLanguageTag("uk")); all.sort((x,y)->collator.compare(x.getDisplayTitle(),y.getDisplayTitle())); }
                else if(sort==Sort.RECENT) all.sort(Comparator.comparingLong((Category c)->{ var e=WatchHistory.latest(c); return e==null?0:-e.time; }));
                // "Continue watching": where you stopped, one click away (only on the plain, unfiltered shelf).
                for(Category c:all)
                    rows.add(new Row((WatchHistory.isFavorite(c)?"★ ":"")+c.getDisplayTitle(),c.getDisplayTitle(),true,()->{origin=View.LIBRARY;open(c);},"",c.getPoster(),metaOf(c)));
                // Also find individual videos by a partial title in non-anime categories.
                if(!libraryQuery.isBlank()) for(Category c:categories()) if(c.getVideos()!=null && (c.getName()==null || !c.getName().startsWith("AniUA:")))
                    for(Video v:c.getVideos()) if(v!=null && CatalogueOrder.matches(v.getTitle(),libraryQuery))
                        rows.add(new Row(v.getTitle(),v.getTitle(),playable(v),()->select(v),url(v)));
            }
            case VOICES -> {
                // Team logos, kind and last update from Mikai; they arrive a moment later and the rows are rebuilt every second.
                var teams=selected.getName()!=null && selected.getName().startsWith("AniUA:")
                        ? TeamLogos.get(selected.getName().substring("AniUA:".length()).trim()) : List.<TeamLogos.Team>of();
                var voices=new LinkedHashMap<String,Set<String>>();
                for(Video v:videos()) voices.computeIfAbsent(v.getDub(),k->new LinkedHashSet<>()).add(v.getEpisode());
                // AniUA lists a team once per player: the copy from a player the mod cannot open is dropped when another one plays.
                var playing=new HashSet<String>();
                voices.keySet().forEach(dub->{ if(videos().stream().anyMatch(v->v.getDub().equals(dub) && playable(v))) playing.add(teamKey(dub)); });
                voices.forEach((dub,episodes)->{
                    var dubVideos=videos().stream().filter(v->v.getDub().equals(dub)).toList();
                    long available=dubVideos.stream().filter(VideoScreenScreen::playable).map(Video::getEpisode).distinct().count();
                    boolean enabled=available>0;
                    if(!enabled && playing.contains(teamKey(dub))) return;
                    String teamName=teamPart(dub), kind=dub.contains("|")?dub.substring(0,dub.lastIndexOf('|')).trim():"";
                    var team=TeamLogos.match(teams,teamName);
                    var listed=TeamDirectory.aniuaFor(teamName);
                    var details=team==null?null:TeamDirectory.details(team.slug());
                    String label=teamName+(listed!=null && listed.verified()?" ✔":"");
                    boolean moonOnly=!enabled && !dubVideos.isEmpty() && dubVideos.stream().allMatch(v->"moon".equalsIgnoreCase(v.getProvider()));
                    String voiceMeta=(kind.isEmpty()?"":kind+" · ")+(enabled ? available+" з "+episodes.size()+" серій" : moonOnly ? "Лише на плеєрі Moon, він зараз не працює" : "Немає доступних потоків");
                    int playedHeight=WatchHistory.height(selected,dub);
                    if(enabled && playedHeight>0) voiceMeta+=" · "+qualityTag(playedHeight);
                    if(details!=null && details.animeCount()>0) voiceMeta+=" · "+details.animeCount()+" аніме";
                    if(team!=null && !team.updated().isBlank()) voiceMeta+=" · оновлено "+team.updated();
                    String logo=team!=null && !team.logo().isBlank() ? team.logo() : listed!=null ? listed.logo() : "";
                    boolean sub=TeamLogos.isSub(dub) || team!=null && team.sub();
                    String badge=dub.contains("+") || team!=null && team.collab() ? "Спільна" : sub ? "Субтитри" : "Озвучка";
                    String hint=(enabled
                            ? dub+"\n"+available+" з "+episodes.size()+" серій доступні."
                            : moonOnly ? dub+"\nЦя озвучка є лише на плеєрі Moon (moonanime). Його сховище відео зараз не відповідає, тож дивитися не вийде, доки він не запрацює або озвучка не з'явиться на іншому плеєрі."
                            : dub+"\nУ цій озвучці зараз немає доступного відеопотоку.")
                            +(team!=null && !team.name().equalsIgnoreCase(dub) ? "\nКоманда: "+team.name() : "")
                            +(listed!=null && listed.verified() ? "\n✔ Верифікована команда AniUA" : "")
                            +(details!=null && !details.description().isBlank() ? "\n\n"+details.description() : "")
                            +(details!=null && details.animeCount()>0 ? "\n\n"+details.animeCount()+" аніме"
                                +(details.views()>0 ? " · "+String.format(Locale.forLanguageTag("uk"),"%,d",details.views())+" переглядів ("+String.format(Locale.forLanguageTag("uk"),"%,d",details.views30())+" за 30 днів)" : "") : "")
                            +(details!=null && !details.links().isEmpty() ? "\n"+String.join(" · ",details.links().keySet()) : "");
                    rows.add(new Row(label,hint,enabled,()->{voice=dub;view=View.EPISODES;page=0;rebuildWidgets();},"",logo,voiceMeta,
                            episodes.isEmpty()?0f:available/(float)episodes.size(),badge));
                });
            }
            case EPISODES -> {
                if(voice.isEmpty()) {
                    for(Video v:videos()) rows.add(new Row(v.getTitle(),v.getTitle(),playable(v),()->select(v),url(v)));
                } else {
                    var grouped=new LinkedHashMap<String,List<Video>>();
                    for(Video v:videos()) if(v.getDub().equals(voice)) grouped.computeIfAbsent(v.getEpisode(),k->new ArrayList<>()).add(v);
                    // Pictures and titles from AniList / Kitsu, "new" from Mikai; both arrive a moment later (rows are rebuilt every second).
                    String slug=selected.getName()!=null && selected.getName().startsWith("AniUA:") ? selected.getName().substring("AniUA:".length()).trim() : "";
                    var pictures=EpisodeThumbs.get(slug);
                    var missing=new ArrayList<String>();
                    var team=TeamLogos.match(TeamLogos.get(slug),voice);
                    var weekAgo=java.time.Instant.now().minus(java.time.Duration.ofDays(7));
                    grouped.forEach((number,variants)->{
                        var playable=variants.stream().filter(VideoScreenScreen::playable).toList();
                        var seen=playable.isEmpty()?null:WatchHistory.get(selected,playable.get(0));
                        var picture=pictures.get(number.replaceFirst("^0+(?=\\d)",""));
                        String still=picture!=null && !picture.thumb().isBlank() ? picture.thumb() : slug.isBlank() ? "" : EpisodeFrameStore.picture(slug,number);
                        if(still.isBlank() && !slug.isBlank()) missing.add(number);
                        String name=picture==null?"":picture.title();
                        String label="Серія "+number+(name.isBlank()?"":" · "+name);
                        boolean partly=seen!=null && !seen.watched && seen.position>=WatchHistory.MIN_RESUME_MS;
                        String meta=playable.isEmpty()?"Недоступна": seen!=null && seen.watched ? "✓ Переглянуто"
                                : partly ? "Зупинився на "+formatTime(seen.position)+(seen.duration>0?" з "+formatTime(seen.duration):"") : "Не переглянуто";
                        if(playable.size()>1) meta+=" · "+plural(playable.size(),"джерело","джерела","джерел");
                        float ratio=seen==null?-1f:seen.watched?1f:partly?(float)seen.fraction():-1f;
                        var added=team==null?null:team.added().get(number.replaceFirst("^0+(?=\\d)",""));
                        String badge=added!=null && added.isAfter(weekAgo)?"Нова":"";
                        rows.add(new Row(label,selected.getDisplayTitle()+"\n"+selected.getSeason()+"\n"+voice+"\n"+(name.isBlank()?"":name+"\n")+
                            (playable.isEmpty()?"Джерело не надало прямого відеопотоку.": "Серія "+number+". Натисни, щоб вибрати; натисни двічі, щоб одразу відтворити."),
                            !playable.isEmpty(),()->{
                                if(playable.size()==1) select(playable.get(0));
                                else {episode=number;view=View.SOURCES;page=0;rebuildWidgets();}
                            },playable.isEmpty()?"":url(playable.get(0)),still,meta,ratio,badge,number));
                    });
                    // Episodes no picture service knows: the server takes a frame from each, once for everybody.
                    if(!missing.isEmpty() && EpisodeThumbs.answered(slug)) EpisodeFrameStore.ask(slug,missing);
                }
            }
            case SOURCES -> {
                int n=0;
                var urls=new HashSet<String>();
                for(Video v:videos()) if(v.getDub().equals(voice) && v.getEpisode().equals(episode) && playable(v) && urls.add(v.getUrl())) {
                    String label="Серія "+episode+" · "+(v.getProvider().isBlank()?"Джерело "+(++n):v.getProvider());
                    rows.add(new Row(label,label,true,()->select(v),url(v)));
                }
            }
        }
    }
    private static String qualityTag(int height) {
        return (height>=1000?1080:height>=700?720:height>=450?480:360)+"p";
    }
    /** Up to four "continue" cards: the half-watched episode, or the one after an episode you finished. */
    private void buildContinue() {
        var target=new ArrayList<Row>();
        var all=new ArrayList<>(categories());
        all.sort(Comparator.comparingLong((Category c)->{ var e=WatchHistory.latest(c); return e==null?0:-e.time; }));
        var saved=new ArrayList<>(rows);
        rows.clear(); addResumeRows(all); target.addAll(rows);
        rows.clear(); rows.addAll(saved);
        continueRows.clear(); continueRows.addAll(target);
    }
    private void addResumeRows(List<Category> visible) {
        var recent=new ArrayList<Category>();
        for(Category c:visible) if(WatchHistory.touched(c)) recent.add(c);
        int shown=0;
        for(Category c:recent) {
            if(shown>=4) break;
            var entry=WatchHistory.latest(c);
            Video current=null;
            for(Video v:c.getVideos()==null?List.<Video>of():c.getVideos())
                if(v!=null && playable(v) && v.getDub().equals(entry.dub) && v.getEpisode().equals(entry.episode)) { current=v; break; }
            if(current==null) continue;
            final Video video=current;
            long position=0; String meta; float ratio=-1f;
            if(entry.watched) {
                Video next=NextEpisode.find(c.getVideos(),video.getUrl());
                if(next==null) continue;
                final Video follow=next;
                meta="Далі: серія "+(follow.getEpisode().isBlank()?follow.getTitle():follow.getEpisode());
                rows.add(new Row("▶ "+c.getDisplayTitle(),"Продовжити: "+meta,true,()->resume(c,follow,0),"",c.getPoster(),meta));
            } else {
                position=entry.position>=WatchHistory.MIN_RESUME_MS ? entry.position : 0;
                meta="Серія "+(video.getEpisode().isBlank()?video.getTitle():video.getEpisode())
                        +(position>0?" · "+formatTime(position)+(entry.duration>0?" / "+formatTime(entry.duration):""):"");
                ratio=position>0 && entry.duration>0 ? (float)entry.fraction() : -1f;
                final long at=position;
                rows.add(new Row("▶ "+c.getDisplayTitle(),"Продовжити: "+meta,true,()->resume(c,video,at),"",c.getPoster(),meta,ratio));
            }
            shown++;
        }
    }
    private void resume(Category category,Video video,long positionMs) {
        if(!detail() && !construction) origin=view;   // "Назад" returns to the tab this was started from
        selected=category; voice=video.getDub(); view=View.EPISODES; page=0; status=""; construction=false;
        select(video); send("play");
        if(positionMs>=WatchHistory.MIN_RESUME_MS) seek(positionMs);
        rebuildWidgets();
        for(int i=0;i<rows.size();i++) if(url(video).equals(rows.get(i).url())) { scrollToItem(i); break; }
        refreshEntries();
    }
    private static String metaOf(Title title) {
        var parts=new ArrayList<String>();
        if(!"Окремий реліз".equals(title.seasonLabel())) parts.add(title.seasonLabel());   // the usual case says nothing: room for year and type
        if(title.year()!=null && !title.year().isBlank()) parts.add(title.year());
        if(title.type()!=null && !title.type().isBlank()) parts.add(title.type().toUpperCase());
        return String.join(" · ",parts);
    }
    /** Ukrainian plural: 1 серія, 2–4 серії, 5–20 серій, 21 серія ... */
    private static String plural(long n,String one,String few,String many) {
        long mod100=n%100, mod10=n%10;
        String word=mod100>=11 && mod100<=14 ? many : mod10==1 ? one : mod10>=2 && mod10<=4 ? few : many;
        return n+" "+word;
    }
    private static String metaOf(Category category) {
        var parts=new ArrayList<String>();
        if(category.getSeason()!=null && !category.getSeason().isBlank() && !"Окремий реліз".equals(category.getSeason())) parts.add(category.getSeason());
        var videos=category.getVideos();
        if(videos!=null) {
            long episodes=videos.stream().filter(Objects::nonNull).map(Video::getEpisode).filter(e->!e.isBlank()).distinct().count();
            boolean film="Фільм".equals(category.getSeason()) && episodes<=1;
            if(!film) parts.add(episodes>0 ? plural(episodes,"серія","серії","серій") : plural(videos.size(),"відео","відео","відео"));
        }
        return String.join(" · ",parts);
    }
    private static String url(Video v) {return v.getUrl()==null?"":v.getUrl();}
    private static boolean playable(Video v) {return v.getUrl()!=null && !v.getUrl().isBlank();}
    /** First playable episode of the chosen voice, or of the voice with the most playable episodes. */
    private Video bestStart() {
        var all=videos();
        String chosen=voice;
        if(chosen.isEmpty()) {
            var counts=new LinkedHashMap<String,Long>();
            for(Video v:all) if(playable(v)) counts.merge(v.getDub(),1L,Long::sum);
            chosen=counts.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse("");
        }
        final String dub=chosen;
        return all.stream().filter(VideoScreenScreen::playable).filter(v->dub.isEmpty() || v.getDub().equals(dub)).findFirst().orElse(null);
    }
    private void playFromStart() {
        Video start=bestStart();
        if(start==null) return;
        select(start);
        send("play");
    }
    private void select(Video video) {
        if(guard()) return;
        Networking.INSTANCE.sendToServer(new PacketControlVideo(menu.getBlockEntity().getBlockPos(),"select",video.getUrl(),""));
    }
    private void refreshEntries() {
        if(construction) return;
        buildRows();
        page=Math.max(0,Math.min(page,maxScroll()));
        java.util.Arrays.fill(assigned,-1);
        layoutEntries();
    }
    private int maxScroll() {
        int lines=(rows.size()+gridColumns-1)/Math.max(1,gridColumns);
        return Math.max(0,headerH+lines*pitchY-(pitchY-itemH)-(listBottom()-gridTop));
    }
    /** Scrolls so the given row is in view (instantly). */
    private void scrollToItem(int index) {
        page=Math.max(0,Math.min(headerH+(index/Math.max(1,gridColumns))*pitchY,maxScroll()));
        scrollShown=page;
    }
    /** Moves the pool to the scroll position and fills each widget with the row it now shows. */
    private void layoutEntries() {
        if(focusItem>=0 && focusedItem()<0 && getFocused()!=null && !entries.contains(getFocused())) focusItem=-1;   // the focus went elsewhere (Tab, a click)
        var playingRoot=screen();
        String currentUrl=playingRoot==null?"":playingRoot.getCurrentVideoUrl();
        int scroll=(int)Math.round(scrollShown), first=(int)Math.max(0,Math.floor((scrollShown-headerH)/pitchY));
        for(var card:continueCards) card.setY(topPos+gridTop+continueTitleY+15-scroll);
        for(int i=0;i<entries.size() && i<poolItem.length;i++) {
            var button=entries.get(i);
            int line=first+i/gridColumns, n=line*gridColumns+i%gridColumns;
            poolItem[i]=n;
            button.setY(topPos+gridTop+headerH+line*pitchY-scroll);
            button.visible=n<rows.size();
            if(button.visible && n==focusItem && getFocused()!=button) { setFocused(button); button.setFocused(true); }
            if(!button.visible || assigned[i]==n) continue;
            assigned[i]=n;
            var row=rows.get(n);
            boolean current=!row.url().isBlank() && row.url().equals(currentUrl);
            if(!(button instanceof CardButton)) button.setMessage(Component.literal((current?"▶ ":"")+row.label()));
            if(button instanceof CinemaButton cb) cb.selected=current;
            if(button instanceof CardButton card) { card.set(row.label(),row.meta(),row.poster(),row.ratio()); card.badge=row.badge(); card.tile=row.tile(); card.current=current; }
            button.active=row.enabled();button.setTooltip(Tooltip.create(Component.literal(row.hint())));
        }
    }
    private boolean inList(double mx,double my) {
        return my>=topPos+gridTop && my<topPos+listBottom() && mx>=leftPos+cx()-PAD && mx<leftPos+cr()+PAD;
    }
    private static final int[] QUALITIES={0,1080,720,480,360};
    private static String qualityLabel() {
        int h=NestworldConfig.MAX_VIDEO_HEIGHT.get();
        return "Якість: "+(h==0?"Авто":h+"p");
    }
    private void cycleQuality() {
        int current=NestworldConfig.MAX_VIDEO_HEIGHT.get(), next=QUALITIES[0];
        for(int i=0;i<QUALITIES.length;i++) if(QUALITIES[i]==current) next=QUALITIES[(i+1)%QUALITIES.length];
        NestworldConfig.MAX_VIDEO_HEIGHT.set(next);
        NestworldConfig.MAX_VIDEO_HEIGHT.save();
        if(qualityButton!=null) qualityButton.setMessage(Component.literal(qualityLabel()));
        ClientVideoManager.getInstance().restartAll();
    }
    private com.nestworld.video.client.util.Display display() {
        var root=screen();
        return root==null?null:ClientVideoManager.getInstance().getDisplay(root.getBlockPos());
    }
    // Player bar geometry shared by drawing, hit-testing and tooltips: a thumbnail on the left, then the title row,
    // the state row with its toggles, the progress bar and (as widgets) the transport row.
    private int cardX() { return leftPos+8; }
    private int cardY() { return topPos+barTop(); }
    private int cardW() { return imageWidth-16; }
    private int cardTextX() { return cardX()+(compact()?8:38); }
    private ClientVideoManager.NextUp nextUp() {
        var root=screen();
        return root==null?null:ClientVideoManager.getInstance().getNextUp(root.getBlockPos());
    }
    private boolean cancelShown() { return nextUp()!=null; }
    /** Right-hand line of the "now playing" card: the countdown with its cancel, or the jump back to the episode list. */
    private String rightText() {
        var up=nextUp();
        if(up!=null) return "Наступна за "+up.seconds()+" с · Скасувати";
        return categoryOfCurrent(null)!=null ? "↩ До списку серій" : null;
    }
    private boolean overRight(double mx,double my,String text) {
        return text!=null && !compact() && mx>=cardX()+cardW()-12-font.width(text) && mx<cardX()+cardW()-8 && my>=cardY()+16 && my<cardY()+28;
    }
    // Two small toggles on the card's state line.
    private int chipX(int index) {
        int x=cardTextX()+font.width("❚❚ Відтворюється")+14;
        if(index>0) x+=font.width("Авто")+10+4;
        return x;
    }
    private int chipW(int index) { return font.width(index==0?"Авто":"Повтор")+10; }
    private boolean overChip(double mx,double my,int index) {
        return !compact() && mx>=chipX(index) && mx<chipX(index)+chipW(index) && my>=cardY()+15 && my<cardY()+28;
    }
    private void chip(GuiGraphics g,int index,String label,boolean on,int mx,int my) {
        int x=chipX(index), y=cardY()+15, w=chipW(index);
        boolean hover=overChip(mx,my,index);
        StarMenuPaint.round(g,x,y,w,13,3,on?(hover?Theme.ACCENT_HOVER:Theme.ACCENT):(hover?Theme.BUTTON_HOVER:Theme.BUTTON));
        g.drawString(font,label,x+5,y+3,on?0xFFFFFFFF:Theme.MUTED,false);
    }
    private boolean overBar(double mx,double my) {
        return compact() ? mx>=cardTextX() && mx<cardX()+cardW()-8 && my>=cardY()+13 && my<cardY()+22
                : mx>=cardTextX() && mx<cardX()+cardW()-8 && my>=cardY()+27 && my<cardY()+38;
    }
    /** Position of the playing video in ms as the viewer's own decoder sees it. */
    private long currentPosition() {
        var root=screen();
        if(root==null) return 0;
        var display=ClientVideoManager.getInstance().getDisplay(root.getBlockPos());
        long position=root.getPlaybackPositionMs();
        if(display!=null) { long media=display.getPlaybackTime(); if(media>=0) position=media; }
        return position;
    }
    private long currentDuration() {
        var root=screen();
        var display=root==null?null:ClientVideoManager.getInstance().getDisplay(root.getBlockPos());
        return display==null?-1:display.getDuration();
    }
    private double barFraction(double mx) {
        double inner=cardX()+cardW()-8-cardTextX();
        return Math.max(0,Math.min(1,(mx-cardTextX())/inner));
    }
    private boolean canSeekOnBar() {
        var root=screen();
        return root!=null && !root.getCurrentVideoUrl().isBlank() && !root.isStopped() && currentDuration()>0;
    }
    /** The release/voice list that contains the video now on the screen, or null when it is not in the catalogue. */
    private Category categoryOfCurrent(Video[] found) {
        var root=screen();
        String url=root==null?"":root.getCurrentVideoUrl();
        if(url.isBlank()) return null;
        for(Category c:categories()) {
            if(c.getVideos()==null) continue;
            for(Video v:c.getVideos()) if(v!=null && url.equals(v.getUrl())) { if(found!=null) found[0]=v; return c; }
        }
        return null;
    }
    /** Back to the episode list of whatever is playing: same release, same voice, on the page that holds it. */
    private void jumpToCurrent() {
        Video[] video=new Video[1];
        Category category=categoryOfCurrent(video);
        if(category==null) return;
        construction=false;
        selected=category;
        voice=video[0].getDub();
        if(!detail() && !construction) origin=view; else if(origin==View.SEARCH && results.isEmpty() && !recommendationsShown) origin=View.LIBRARY;
        view=View.EPISODES;
        page=0;
        status="";
        rebuildWidgets();
        String url=video[0].getUrl();
        for(int i=0;i<rows.size();i++) if(url.equals(rows.get(i).url())) { scrollToItem(i); break; }
        refreshEntries();
    }
    private void seek(long deltaMs) {
        if(guard()) return;
        if(screen()!=null) Networking.INSTANCE.sendToServer(new PacketControlVideo(menu.getBlockEntity().getBlockPos(),"seek_by",deltaMs));
    }
    private static String formatTime(long millis) {
        long totalSeconds=Math.max(0,millis)/1000;
        long hours=totalSeconds/3600, minutes=(totalSeconds/60)%60, seconds=totalSeconds%60;
        return hours>0?String.format(Locale.ROOT,"%d:%02d:%02d",hours,minutes,seconds):String.format(Locale.ROOT,"%02d:%02d",minutes,seconds);
    }
    /** Facts about the screen being built, so the free space of the tab is useful. */
    private void drawScreenInfo(GuiGraphics g, int x, int y, int width, int cols, int rows) {
        var lines = new ArrayList<String>();
        lines.add("Розмір: " + cols + " × " + rows + " блоків (" + cols * rows + " шт.)");
        lines.addAll(fitAdvice(cols, rows));
        var root = screen();
        var display = root == null ? null : com.nestworld.video.client.ClientVideoManager.getInstance().getDisplay(root.getBlockPos());
        var size = display == null ? null : display.getDimensions();
        if (size != null && size.width > 0 && size.height > 0)
            lines.add("Відео зараз: " + size.width + "×" + size.height + " · ≈" + Math.round(Math.max(size.width / (double) cols, size.height / (double) rows)) + " пікс. на блок");
        else lines.add("Відео зараз не грає");
        lines.add("Глядачі: " + (viewerCount < 0 ? "…" : viewerCount));
        if (root != null) lines.add(root.getSessionOwner() == null || root.isStopped() ? "Сеанс: вільний"
                : "Сеанс веде: " + (root.getSessionOwnerName().isBlank() ? "?" : root.getSessionOwnerName()) + (root.isSessionProtection() ? " (захищено)" : ""));
        // Comfortable viewing: the picture fills about 40° of the view (the cinema guideline), from 50° (close) to 30° (far).
        double aspect = size != null && size.width > 0 && size.height > 0 ? size.width / (double) size.height : 16.0 / 9.0;
        double picture = Math.min(cols, rows * aspect);
        long best = Math.round(picture / (2 * Math.tan(Math.toRadians(20)))), near = Math.round(picture / (2 * Math.tan(Math.toRadians(25)))),
                far = Math.round(picture / (2 * Math.tan(Math.toRadians(15))));
        lines.add("Рекомендована відстань: ≈" + best + " бл. (від " + near + " до " + far + ")"
                + (best > com.nestworld.video.NestworldConfig.MAX_STREAM_DISTANCE.get() ? " — більше за дальність дії" : ""));
        lines.add("Працює на відстані до " + com.nestworld.video.NestworldConfig.MAX_STREAM_DISTANCE.get() + " блоків");
        g.drawString(font, "Про екран", x, y, GOLD, false);
        int row = y + 14;
        for (String line : lines) {
            for (var part : font.split(Component.literal(line), width)) { g.drawString(font, part, x, row, MUTED, false); row += 11; }
            row += 3;
        }
    }
    /** Width / height of the picture: the video on the screen now, else 16:9. */
    private double videoAspect() {
        var root = screen();
        var display = root == null ? null : ClientVideoManager.getInstance().getDisplay(root.getBlockPos());
        var size = display == null ? null : display.getDimensions();
        return size != null && size.width > 0 && size.height > 0 ? size.width / (double) size.height : 16.0 / 9.0;
    }
    /** Where the black bars go for this size, and the nearest sizes without them (how many columns / rows to add or remove). */
    private List<String> fitAdvice(int cols, int rows) {
        double a = videoAspect(), s = cols / (double) rows;
        var root = screen();
        var display = root == null ? null : ClientVideoManager.getInstance().getDisplay(root.getBlockPos());
        var size = display == null ? null : display.getDimensions();
        var lines = new ArrayList<String>();
        lines.add(size != null && size.width > 0 ? "Відео: " + size.width + "×" + size.height : "Відео: 16:9 (зараз нічого не грає)");
        if (Math.abs(s - a) / a < 0.01) { lines.add("Відео заповнює екран повністю, без чорних смуг."); return lines; }
        if (s > a) lines.add("Чорні смуги зліва і справа: по " + blocks((cols - rows * a) / 2) + " бл.");
        else lines.add("Чорні смуги зверху і знизу: по " + blocks((rows - cols / a) / 2) + " бл.");
        int[] exact = fit(a, cols, rows, 0.006), near = fit(a, cols, rows, 0.03);
        if (exact != null) lines.add("Без смуг: " + exact[0] + " × " + exact[1] + " — " + change(cols, rows, exact[0], exact[1]));
        if (near != null && (exact == null || Math.abs(near[0] - cols) + Math.abs(near[1] - rows) < Math.abs(exact[0] - cols) + Math.abs(exact[1] - rows)))
            lines.add("Майже без смуг: " + near[0] + " × " + near[1] + " — " + change(cols, rows, near[0], near[1]));
        return lines;
    }
    private static String blocks(double value) { return String.format(Locale.forLanguageTag("uk"), "%.1f", value); }
    /** The size closest to cols × rows (fewest blocks changed) whose proportions are within {@code tolerance} of the video's. */
    private static int[] fit(double aspect, int cols, int rows, double tolerance) {
        int[] best = null; int bestScore = Integer.MAX_VALUE;
        for (int r = 1; r <= ScreenLayout.MAX_SIZE; r++) {
            int c = (int) Math.round(r * aspect);
            if (c < 1 || c > ScreenLayout.MAX_SIZE || Math.abs(c / (double) r - aspect) / aspect > tolerance) continue;
            int score = Math.abs(c - cols) + Math.abs(r - rows);
            if (score < bestScore) { bestScore = score; best = new int[]{c, r}; }
        }
        return best;
    }
    private static String change(int cols, int rows, int toCols, int toRows) {
        var parts = new ArrayList<String>();
        if (toCols != cols) parts.add((toCols > cols ? "додай " : "прибери ") + plural(Math.abs(toCols - cols), "стовпець", "стовпці", "стовпців"));
        if (toRows != rows) parts.add((toRows > rows ? "додай " : "прибери ") + plural(Math.abs(toRows - rows), "ряд", "ряди", "рядів"));
        return String.join(" і ", parts);
    }
    private void refreshPreview() {
        if (minecraft != null && minecraft.level != null && menu.getBlockEntity() != null)
            preview = ScreenLayout.detect(minecraft.level, menu.getBlockEntity().getBlockPos());
    }
    private void initConstruction() {
        refreshPreview();
        int bw = (cw() - 4) / 2;
        assemble = button(tr("assemble"), cx(), cy1() - 20, bw, b -> send("assemble"));
        ((CinemaButton) assemble).primary = true; ((CinemaButton) assemble).centered = true;
        var separate = button(tr("separate"), cx() + bw + 4, cy1() - 20, bw, b -> send("reset_layout"));
        ((CinemaButton) separate).centered = true;
        separate.setTooltip(Tooltip.create(tr("separate_hint")));
    }
    // The access tab in sections: owner, who controls the screen (three modes side by side), the session, and the list of
    // players: a search among the players online on the left (click to add), the list on the right.
    private int accessListTop() { return cy0() + 160; }
    private int accessPerColumn() { return Math.max(1, (cy1() - 14 - accessListTop()) / 22); }
    private final List<Button> suggestionButtons = new ArrayList<>();
    private final List<String> suggestionNames = new ArrayList<>();
    /** Who controls the screen. */
    private void initAccess() {
        var root = screen();
        int X = cx(), Y = cy0(), W = cw(), half = (W - 6) / 2;
        boolean manage = managesScreen();
        boolean ownerless = root != null && root.getScreenOwner() == null;
        suggestionButtons.clear(); suggestionNames.clear();
        if (root != null && (ownerless || manage && minecraft != null && minecraft.player != null && !minecraft.player.getUUID().equals(root.getScreenOwner())))
            button(ownerless ? "Зробити екран своїм" : "Забрати екран собі", X + W - 150, Y - 1, 150, b -> send("claim_screen"))
                    .setTooltip(Tooltip.create(Component.literal(ownerless
                            ? "Екран поставлено до появи власників, тому ним можуть керувати всі. Станеш власником: зможеш обмежити, хто ним керує."
                            : "Як оператор: зробити власником екрана себе.")));
        // Who controls it: the three modes as one segmented control.
        var mode = root == null ? com.nestworld.video.session.ScreenAccess.ALL : root.getAccess();
        String[] hints = {"Керувати може будь-хто поруч, а поки йде відео — той, хто його запустив (захист сеансу).",
                "Лише власник і гравці зі списку нижче.", "Лише власник."};
        var modes = com.nestworld.video.session.ScreenAccess.values();
        int mw = (W - 8) / modes.length;
        for (int i = 0; i < modes.length; i++) {
            final int ordinal = i;
            var b = (CinemaButton) button(modes[i].label, X + i * (mw + 4), Y + 36, mw, x -> Networking.INSTANCE.sendToServer(
                    new PacketControlVideo(menu.getBlockEntity().getBlockPos(), "access_mode", ordinal)));
            b.centered = true; b.selected = modes[i] == mode;
            b.active = root != null && (manage || ownerless);
            b.setTooltip(Tooltip.create(Component.literal(hints[i] + "\nВласник і оператори керують завжди. Інші не можуть розібрати чи зламати екран.")));
        }
        // The session.
        protectButton = button("Захист сеансу", X, Y + 86, half, b -> {
            var current = screen();
            if (current != null) Networking.INSTANCE.sendToServer(new PacketControlVideo(menu.getBlockEntity().getBlockPos(), "session_lock", current.isSessionProtection() ? 0L : 1L));
        });
        protectButton.setTooltip(Tooltip.create(Component.literal("Увімкнено: поки йде відео, зупиняти й перемикати його може лише той, хто його запустив (і оператор).\nВимкнено: керувати може будь-хто поруч.")));
        releaseButton = button("Звільнити сеанс", X + half + 6, Y + 86, half, b ->
                Networking.INSTANCE.sendToServer(new PacketControlVideo(menu.getBlockEntity().getBlockPos(), "session_release")));
        releaseButton.setTooltip(Tooltip.create(Component.literal("Прибрати власника сеансу: після цього відео може взяти під керування будь-хто.")));
        // The list: search the players online, click one to add.
        trustBox = new CinemaEditBox(font, leftPos + X, topPos + Y + 124, W, 20, Component.literal("Пошук гравця"));
        trustBox.setMaxLength(16); trustBox.setHint(Component.literal("Пошук гравця онлайн…"));
        trustBox.setValue(trustName); trustBox.setResponder(value -> { trustName = value; refreshSuggestions(); });
        trustBox.active = trustBox.visible = manage;
        if (manage) addRenderableWidget(trustBox);
        int perColumn = accessPerColumn();
        for (int i = 0; i < perColumn && manage; i++) {
            final int index = i;
            var b = (CinemaButton) button("", X, accessListTop() + i * 22, half, x -> {
                if (index < suggestionNames.size()) addTrusted(suggestionNames.get(index));
            });
            b.icon = Icons.PERSON;
            b.setTooltip(Tooltip.create(Component.literal("Додати до списку")));
            suggestionButtons.add(b);
        }
        refreshSuggestions();
        if (root != null) {
            int i = 0;
            for (var entry : root.getTrusted().entrySet()) {
                if (i >= perColumn) break;
                String id = entry.getKey().toString();
                var remove = iconButton(button("×", X + W - 20, accessListTop() + i * 22, 20, b -> Networking.INSTANCE.sendToServer(
                        new PacketControlVideo(menu.getBlockEntity().getBlockPos(), "trust_remove", id, ""))), Icons.CLOSE);
                remove.active = manage;
                remove.setTooltip(Tooltip.create(Component.literal("Прибрати " + entry.getValue() + " зі списку")));
                i++;
            }
        }
        accessSignature = accessSignature(root);
    }
    /** Players online whose name contains what was typed, not yet on the list and not you. */
    private void refreshSuggestions() {
        suggestionNames.clear();
        var root = screen();
        var connection = minecraft == null ? null : minecraft.getConnection();
        if (connection != null && root != null) {
            String query = trustName.trim().toLowerCase(Locale.ROOT);
            var listed = new HashSet<String>();
            for (var name : root.getTrusted().values()) listed.add(name.toLowerCase(Locale.ROOT));
            String self = minecraft.player == null ? "" : minecraft.player.getGameProfile().getName();
            connection.getOnlinePlayers().stream().map(info -> info.getProfile().getName())
                    .filter(name -> !name.equalsIgnoreCase(self) && !listed.contains(name.toLowerCase(Locale.ROOT)) && name.toLowerCase(Locale.ROOT).contains(query))
                    .sorted(String.CASE_INSENSITIVE_ORDER).forEach(suggestionNames::add);
        }
        for (int i = 0; i < suggestionButtons.size(); i++) {
            var b = suggestionButtons.get(i);
            b.visible = i < suggestionNames.size();
            if (b.visible) b.setMessage(Component.literal(suggestionNames.get(i)));
        }
    }
    private void addTrusted(String name) {
        if (name.isBlank()) return;
        Networking.INSTANCE.sendToServer(new PacketControlVideo(menu.getBlockEntity().getBlockPos(), "trust_add", name, ""));
        trustName = "";
        if (trustBox != null) trustBox.setValue("");
    }
    /** Enter in the search: the first player found, or the typed name as it is (someone who played here before). */
    private void addTrusted() { addTrusted(suggestionNames.isEmpty() ? trustName.trim() : suggestionNames.get(0)); }
    /** What the access tab shows, to rebuild it when the server changes any of it. */
    private static String accessSignature(VideoScreenBlockEntity root) {
        return root == null ? "" : root.getScreenOwner() + "|" + root.getAccess() + "|" + root.getTrusted().keySet();
    }
    private void sectionHeader(GuiGraphics g, String title, int y) { g.drawString(font, title, leftPos + cx(), topPos + y, GOLD, false); }
    private void drawAccess(GuiGraphics g, VideoScreenBlockEntity root) {
        int X = cx(), Y = cy0(), W = cw(), half = (W - 6) / 2;
        String owner = root == null ? "" : root.getScreenOwner() == null ? "немає (екран поставлено раніше), керують усі"
                : root.getScreenOwnerName().isBlank() ? "?" : root.getScreenOwnerName();
        Icons.draw(g, Icons.PERSON, leftPos + X, topPos + Y + 4, MUTED);
        text(g, Component.literal("Власник: " + owner), X + 14, Y + 5, TEXT, W - 170);
        sectionHeader(g, "Хто керує екраном", Y + 24);
        if (root != null) {
            sectionHeader(g, "Сеанс", Y + 74);
            String session = root.getSessionOwner() == null || root.isStopped() ? "вільний"
                    : "веде " + (root.getSessionOwnerName().isBlank() ? "?" : root.getSessionOwnerName()) + (root.isSessionProtection() ? " (захищено)" : "");
            text(g, Component.literal(session), X + font.width("Сеанс") + 8, Y + 74, MUTED, W - 60);
            sectionHeader(g, "Гравці, які можуть керувати (" + root.getTrusted().size() + "/" + VideoScreenBlockEntity.MAX_TRUSTED + ")", Y + 112);
            if (root.getAccess() != com.nestworld.video.session.ScreenAccess.LIST)
                text(g, Component.literal("діє в режимі «Список»"), X + W - font.width("діє в режимі «Список»"), Y + 112, Theme.DIM, W);
            int top = accessListTop();
            text(g, Component.literal(managesScreen() ? "Онлайн — натисни, щоб додати" : "Онлайн"), X, top - 11, Theme.DIM, half);
            text(g, Component.literal("У списку"), X + half + 6, top - 11, Theme.DIM, half);
            if (managesScreen() && suggestionNames.isEmpty())
                text(g, Component.literal(trustName.isBlank() ? "Інших гравців онлайн немає" : "Нікого не знайдено"), X + 4, top + 6, Theme.DIM, half);
            int i = 0, perColumn = accessPerColumn();
            for (var name : root.getTrusted().values()) {
                if (i >= perColumn) break;
                int x = X + half + 6, y = top + i * 22;
                StarMenuPaint.round(g, leftPos + x, topPos + y, half - 24, 20, 2, Theme.CARD);
                Icons.draw(g, Icons.PERSON, leftPos + x + 6, topPos + y + 6, Theme.ACCENT_TEXT);
                text(g, Component.literal(name), x + 20, y + 6, TEXT, half - 50);
                i++;
            }
            if (root.getTrusted().isEmpty()) text(g, Component.literal("Порожньо"), X + half + 10, top + 6, Theme.DIM, half);
        }
        if (!managesScreen()) g.drawWordWrap(font, Component.literal("Змінювати доступ може лише власник екрана або оператор."),
                leftPos + X, topPos + cy1() - 10, W, MUTED);
    }

    private boolean assembled() {
        var root = screen();
        return preview != null && preview.valid() && root != null
                && root.getBlockPos().equals(preview.origin())
                && root.getScreenCols() == preview.cols() && root.getScreenRows() == preview.rows();
    }

    @Override protected void containerTick() {
        if(wantRecommended && !loading && !construction) { wantRecommended=false; showRecommended(recommendedMode); }
        super.containerTick();
        if(++ticks%20==0) { if(construction) refreshPreview();else refreshEntries(); }
        if(accessTab && construction && !accessSignature.equals(accessSignature(screen()))) rebuildWidgets();
        else if(accessTab && construction && ticks%20==0) refreshSuggestions();   // players join and leave
        if(ticks%40==0) send("viewers");
        updateControls();
    }
    private void updateControls() {
        boolean locked=lockedForMe();
        var root=screen();boolean has=root!=null && !root.getCurrentVideoUrl().isBlank();
        if(play!=null) play.active=has && !root.isPlaying() && !locked;
        if(pause!=null) pause.active=has && root.isPlaying() && !locked;
        if(stop!=null) stop.active=has && !root.isStopped() && !locked;
        if(volumeSlider!=null) volumeSlider.active=display()!=null;
        if(skipIntro!=null) skipIntro.active=has && !root.isStopped() && !locked;
        if(skipBack!=null) skipBack.active=has && !root.isStopped() && !locked;
        if(skipForward!=null) skipForward.active=has && !root.isStopped() && !locked;
        if(construction) {
            if(assemble!=null) assemble.active=preview!=null && preview.valid() && !assembled() && !noAccess();
            if(protectButton!=null && root!=null) {
                protectButton.setMessage(Component.literal("Захист сеансу: "+(root.isSessionProtection()?"увімкнено":"вимкнено")));
                protectButton.active=!locked;
            }
            if(releaseButton!=null && root!=null) releaseButton.active=!locked && root.getSessionOwner()!=null;
            return;
        }
        if(searchButton!=null) searchButton.active=!loading && query.trim().length()>=2;
    }
    @Override protected void renderLabels(GuiGraphics g,int mx,int my) {}
    private void text(GuiGraphics g,Component value,int x,int y,int color,int maxWidth) {
        g.drawString(font,font.plainSubstrByWidth(value.getString(),Math.max(1,maxWidth)),leftPos+x,topPos+y,color,false);
    }
    @Override protected void renderBg(GuiGraphics g,float partialTick,int mouseX,int mouseY) {
        int L=leftPos,T=topPos,W=imageWidth,H=imageHeight;
        StarMenuPaint.panel(g,L,T,W,H,Theme.WINDOW,0);
        // Header: the logo, the title, who leads the session and how many watch; a red line under it.
        StarMenuPaint.round(g,L+9,T+6,14,14,3,Theme.ACCENT);
        g.drawString(font,"N",L+9+(14-font.width("N"))/2,T+9,0xFFFFFFFF,false);
        String title="NestWorld · Кінотеатр";
        g.drawString(font,title,L+29,T+9,TEXT,false);
        g.fill(L+8,T+HEAD-2,L+W-8,T+HEAD-1,Theme.ACCENT);
        var screen=screen();
        String viewers="Глядачі: "+(viewerCount<0?"…":viewerCount);
        g.drawString(font,viewers,L+W-34-font.width(viewers),T+9,MUTED,false);
        Icons.draw(g,Icons.PERSON,L+W-34-font.width(viewers)-13,T+8,MUTED);
        if(screen!=null && screen.isSessionProtection() && screen.getSessionOwner()!=null && !screen.isStopped() && !screen.getCurrentVideoUrl().isBlank()) {
            boolean mine=minecraft!=null && minecraft.player!=null && screen.getSessionOwner().equals(minecraft.player.getUUID());
            int x=compact()?headerNavEnd()+8:29+font.width(title)+14;
            text(g,Component.literal(mine?"Ваш сеанс":"Сеанс веде "+screen.getSessionOwnerName()),x,9,mine?GOLD:Theme.ERROR,Math.max(40,W-34-font.width(viewers)-12-x));
        }
        // Panels: the sidebar, the content, the release info (wide windows) and the player bar.
        int top=T+panelTop(), bottom=T+panelBottom();
        if(sideW()>0) {
            StarMenuPaint.frame(g,L+8,top,sideW(),bottom-top,3,Theme.PANEL,Theme.LINE);
            g.fill(L+14,top+5+69,L+8+sideW()-6,top+5+70,Theme.LINE);
            g.fill(L+14,bottom-30,L+8+sideW()-6,bottom-29,Theme.LINE);
        }
        int mainL=L+cx()-PAD, mainR=L+cr()+PAD;
        StarMenuPaint.frame(g,mainL,top,mainR-mainL,bottom-top,3,Theme.PANEL,Theme.LINE);
        if(rightW()>0) {
            StarMenuPaint.frame(g,L+W-8-rightW(),top,rightW(),bottom-top,3,Theme.PANEL,Theme.LINE);
            drawInfoPanel(g);
        }
        StarMenuPaint.frame(g,cardX(),cardY(),cardW(),bar(),3,Theme.PANEL,Theme.LINE);
        if(construction && accessTab) drawAccess(g,screen);
        else if(construction) drawConstruction(g,screen);
        else drawBrowser(g);
        drawPlayer(g,screen,mouseX,mouseY);
    }
    private void drawConstruction(GuiGraphics g,VideoScreenBlockEntity screen) {
        int pw = (cw() - 12) / 2, ph = cy1() - cy0() - 70;
        int cols = preview != null && preview.valid() ? preview.cols() : screen == null ? 1 : screen.getScreenCols();
        int rows = preview != null && preview.valid() ? preview.rows() : screen == null ? 1 : screen.getScreenRows();
        float scale = Math.min((pw - 10f) / cols, (ph - 10f) / rows);
        int w = Math.max(1, (int)(cols * scale)), h = Math.max(1, (int)(rows * scale));
        int x = leftPos + cx() + (pw - w) / 2, y = topPos + cy0() + (ph - h) / 2;
        StarMenuPaint.round(g, leftPos + cx(), topPos + cy0(), pw, ph, 4, Theme.WELL);
        // The screen as it will look: black where the bars are, the picture in its own proportions, the blocks over both.
        g.fill(x, y, x + w, y + h, 0xFF050506);
        double a = videoAspect();
        int vw = w, vh = h;
        if (w / (double) h > a) vw = (int) Math.round(h * a); else vh = (int) Math.round(w / a);
        int vx = x + (w - vw) / 2, vy = y + (h - vh) / 2;
        g.fillGradient(vx, vy, vx + vw, vy + vh, 0xFF7A3030, 0xFF2E1414);
        if (vw >= 14 && vh >= 14) Icons.draw(g, Icons.PLAY, vx + (vw - Icons.SIZE) / 2, vy + (vh - Icons.SIZE) / 2, 0xC0FFFFFF);
        if (scale >= 5) {
            for (int c = 1; c < cols; c++) g.fill(x + (int)(c * scale), y, x + (int)(c * scale) + 1, y + h, 0x30FFFFFF);
            for (int r = 1; r < rows; r++) g.fill(x, y + (int)(r * scale), x + w, y + (int)(r * scale) + 1, 0x30FFFFFF);
        }
        g.renderOutline(x, y, w, h, Theme.LINE);
        g.drawCenteredString(font, cols + " × " + rows, leftPos + cx() + pw / 2, topPos + cy0() + ph + 5, GOLD);
        int hx = leftPos + cx() + pw + 12;
        g.drawWordWrap(font, tr("build_hint", ScreenLayout.MAX_SIZE, ScreenLayout.MAX_SIZE), hx, topPos + cy0() + 2, pw, TEXT);
        drawScreenInfo(g, hx, topPos + cy0() + 2 + font.split(tr("build_hint", ScreenLayout.MAX_SIZE, ScreenLayout.MAX_SIZE), pw).size() * 9 + 12, pw, cols, rows);
        Component status = preview != null && preview.valid()
                ? assembled() ? tr("assembled", cols, rows) : tr("ready", cols * rows) : tr("error." + (preview == null ? "missing" : preview.error()));
        g.drawWordWrap(font, status, leftPos + cx(), topPos + cy1() - 44, cw(), preview != null && preview.valid() ? GOLD : Theme.ERROR);
    }
    private void sectionTitle(GuiGraphics g,String[] icon,String title,int y) {
        Icons.draw(g,icon,leftPos+cx(),topPos+y,Theme.ACCENT_TEXT);
        g.drawString(font,title,leftPos+cx()+14,topPos+y+1,TEXT,false);
    }
    private void drawBrowser(GuiGraphics g) {
        if(view==View.SEARCH && !detail()) {
            int scroll=(int)Math.round(scrollShown);
            g.enableScissor(leftPos+cx()-PAD,topPos+gridTop,leftPos+cr()+PAD,topPos+listBottom());
            if(continueTitleY>=0) sectionTitle(g,Icons.PLAY,"Продовжити перегляд",gridTop+continueTitleY-scroll);
            String label=seasonsOf!=null ? seasonsOf : recommendationsShown ? "Рекомендації · "+Arrays.stream(SECTIONS).filter(m->m[0].equals(recommendedMode)).map(m->m[1]).findFirst().orElse("")
                    : !results.isEmpty() ? "Результати пошуку" : "Пошук";
            if(gridTitleY>=0) sectionTitle(g,seasonsOf!=null?Icons.LIBRARY:recommendationsShown?Icons.STAR:Icons.SEARCH,label,gridTop+gridTitleY-scroll);
            if(rows.isEmpty()) g.drawWordWrap(font,Component.literal(status),leftPos+cx(),topPos+gridTop+gridTitleY+16-scroll,cw(),MUTED);
            else if(!status.isBlank()) {   // "Завантажую серії…", an error: on the title line, right-aligned
                String note=font.plainSubstrByWidth(status,Math.max(40,cw()-font.width(label)-30));
                g.drawString(font,note,leftPos+cr()-font.width(note),topPos+gridTop+gridTitleY+1-scroll,loading?MUTED:Theme.ACCENT_TEXT,false);
            }
            g.disableScissor();
            drawScrollbar(g);
            return;
        }
        boolean noPlayableVoice=detail() && view==View.EPISODES && !voice.isBlank()
                && !rows.isEmpty() && rows.stream().noneMatch(Row::enabled);
        String line=detail() ? selected.getSeason()+(view==View.VOICES?" · Вибери озвучку":voice.isBlank()?"":" · "+voice)
                +(noPlayableVoice?" · немає доступних потоків":"") : status;
        text(g,Component.literal(line),listLeft(),cy0()+28,MUTED,cr()-listLeft()-(view==View.SEARCH && !detail() ? 3*64 : 0));
        if(posterWidth()>0) drawPoster(g,leftPos+cx(),topPos+listTop(),posterHeight()*2/3,posterHeight());
        if(rows.isEmpty()) {
            var release=detail()?ReleaseInfo.get(slugOf(selected)):null;
            String empty=loading?"Завантаження…":release!=null && release.upcoming()
                    ? ("Фільм".equals(selected.getSeason())?"Фільм":"Реліз")+" ще не вийшов. "+(release.start()>0?"Вихід: "+release.premiere()+".":"Вихід скоро, дату ще не оголосили.")
                    :detail() && "Фільм".equals(selected.getSeason())
                    ? "Це фільм. AniUA не передав доступного відеопотоку для цього релізу."
                    : detail()?"На AniUA ще немає серій цього релізу з українською озвучкою.":
                    view==View.LIBRARY?(favoritesOnly?"У вибраному порожньо. Познач релізи зірочкою ☆.":"Нічого не знайдено. Знайди аніме у вкладці AniUA."):status;
            if(!empty.equals(line)) g.drawWordWrap(font,Component.literal(empty),leftPos+listLeft(),topPos+listTop()+3,cr()-listLeft(),MUTED);
        }
        drawScrollbar(g);
    }
    /** A thin bar along the list's right edge, when it is longer than the view. */
    private void drawScrollbar(GuiGraphics g) {
        int max=maxScroll(); if(max<=0) return;
        int area=listBottom()-gridTop, content=area+max, thumb=Math.max(14,area*area/content);
        int x=leftPos+cr()+2, y=topPos+gridTop;
        g.fill(x,y,x+2,y+area,Theme.LINE);
        int ty=y+(int)Math.round((area-thumb)*Math.max(0,Math.min(1,scrollShown/max)));
        g.fill(x,ty,x+2,ty+thumb,Theme.ACCENT);
    }
    private void drawPoster(GuiGraphics g,int x,int y,int w,int h) {
        StarMenuPaint.round(g,x,y,w,h,4,Theme.WELL);
        if(poster.texture()!=null) {   // cover: the picture fills the whole slot (cropped at the sides or ends), no bars
            float scale=Math.max(w/(float)poster.width(),h/(float)poster.height());
            int uw=Math.max(1,Math.round(w/scale)),vh=Math.max(1,Math.round(h/scale));
            g.blit(poster.texture(),x,y,w,h,(poster.width()-uw)/2f,(poster.height()-vh)/4f,uw,vh,poster.width(),poster.height());
            StarMenuPaint.maskCorners(g,x,y,w,h,3,Theme.PANEL);
        } else {
            String title=selected.getDisplayTitle();
            String initial=title==null||title.isBlank()?"?":title.substring(0,1).toUpperCase();
            g.pose().pushPose();
            g.pose().translate(x+w/2f,y+h/2f-12,0);
            g.pose().scale(3f,3f,1f);
            g.drawCenteredString(font,initial,0,0,Theme.DIM);
            g.pose().popPose();
        }
    }
    /** The right panel of a release page: poster, title, tags and a few facts; "Дивитись" sits at its bottom (a widget). */
    /** The description scrolls on its own (mouse wheel over it); where it is, to catch the wheel. */
    private int descScroll, descMax;
    private int[] descArea;
    private String descSlug = "";
    private void drawInfoPanel(GuiGraphics g) {
        descArea=null;
        if(selected==null) return;
        int x=leftPos+imageWidth-8-rightW()+8, w=rightW()-16, y=topPos+panelTop()+8;
        int limit=topPos+panelBottom()-8-(resume!=null?44:20)-6;
        String slug=selected.getName()!=null && selected.getName().startsWith("AniUA:") ? selected.getName().substring("AniUA:".length()).trim() : "";
        if(!slug.equals(descSlug)) { descSlug=slug; descScroll=0; }
        var info=ReleaseInfo.get(slug);
        // The poster gets a bit under half the height: the rest is for the title, the facts and the description.
        int ph=Math.min(w*3/2,Math.max(0,(limit-y)*45/100));
        if(ph>=48) { drawPoster(g,x,y,w,ph); y+=ph+8; }
        var titleLines=font.split(Component.literal(selected.getDisplayTitle()),w);
        for(int i=0;i<Math.min(2,titleLines.size());i++) { g.drawString(font,titleLines.get(i),x,y,TEXT,false); y+=10; }
        y+=3;
        int tx=x;
        String[] tags={selected.getSeason(),voice,info.age()};
        for(int i=0;i<tags.length;i++) {
            String tag=tags[i];
            if(tag==null || tag.isBlank()) continue;
            boolean age=i==2;
            String t=font.plainSubstrByWidth(tag,w-8);
            int tw=font.width(t)+8;
            if(tx>x && tx+tw>x+w) { tx=x; y+=15; }
            StarMenuPaint.round(g,tx,y,tw,13,3,Theme.ACCENT);
            if(!age) StarMenuPaint.round(g,tx+1,y+1,tw-2,11,2,Theme.ACCENT_SOFT);
            g.drawString(font,t,tx+4,y+3,age?0xFFFFFFFF:TEXT,false);
            tx+=tw+4;
        }
        y+=18;
        if(info.score()>0) {
            Icons.draw(g,Icons.STAR,x,y-1,0xFFFFC94A);
            String score=String.format(Locale.ROOT,"%.1f",info.score());
            g.drawString(font,score,x+13,y,TEXT,false);
            if(info.votes()>0) g.drawString(font,"("+String.format(Locale.forLanguageTag("uk"),"%,d",info.votes())+")",x+17+font.width(score),y,MUTED,false);
            if(!info.status().isBlank()) g.drawString(font,info.status(),x+w-font.width(info.status()),y,MUTED,false);
            y+=13;
        }
        var all=videos();
        long episodes=all.stream().map(Video::getEpisode).filter(e->!e.isBlank()).distinct().count();
        long voices=all.stream().map(Video::getDub).filter(d->d!=null && !d.isBlank()).distinct().count();
        var facts=new ArrayList<String[]>();
        if(info.upcoming()) facts.add(new String[]{"Вихід",info.premiere()});
        if(episodes>0) facts.add(new String[]{"Серій",episodes+(info.minutes()>0?" × "+info.minutes()+" хв":"")});
        else if(!all.isEmpty()) facts.add(new String[]{"Відео",String.valueOf(all.size())});
        if(voices>0) facts.add(new String[]{"Озвучок",String.valueOf(voices)});
        int height=voice.isBlank()?0:WatchHistory.height(selected,voice);
        if(height>0) facts.add(new String[]{"Якість",qualityTag(height)});
        for(String[] fact:facts) {
            if(y+9>limit) break;
            g.drawString(font,fact[0],x,y,MUTED,false);
            g.drawString(font,fact[1],x+w-font.width(fact[1]),y,TEXT,false);
            y+=12;
        }
        // The chosen voice's team: its links and the other anime it voiced, as small chips (clicked in mouseClicked).
        infoChips.clear();
        var team=voice.isBlank() || slug.isBlank() ? null : TeamLogos.match(TeamLogos.get(slug),voice);
        if(team!=null) {
            var chips=new LinkedHashMap<String,Runnable>();
            var listed=TeamDirectory.aniuaFor(voice);
            var links=new LinkedHashMap<>(TeamDirectory.details(team.slug()).links());
            if(!links.containsKey("Telegram") && listed!=null && listed.telegram().startsWith("https://")) links.put("Telegram",listed.telegram());
            final var chosen=team;
            chips.put("Інші аніме команди",()->showTeamAnime(chosen));
            links.forEach((name,url)->chips.put(name,()->openLink(url)));
            y+=2;
            int cxp=x;
            for(var chip:chips.entrySet()) {
                int cw=font.width(chip.getKey())+10;
                if(cxp>x && cxp+cw>x+w) { cxp=x; y+=15; }
                if(y+13>limit) break;
                boolean hover=lastMouseX>=cxp && lastMouseX<cxp+cw && lastMouseY>=y && lastMouseY<y+13;
                StarMenuPaint.round(g,cxp,y,cw,13,2,hover?Theme.BUTTON_HOVER:Theme.BUTTON);
                g.drawString(font,chip.getKey(),cxp+5,y+3,hover?0xFFFFFFFF:TEXT,false);
                infoChips.add(new Object[]{new int[]{cxp,y,cw,13},chip.getValue()});
                cxp+=cw+4;
            }
            y+=17;
        }
        // The synopsis in what is left, scrolled with the mouse wheel over it.
        y+=4;
        if(!info.synopsis().isBlank() && limit-y>=20) {
            var lines=font.split(Component.literal(info.synopsis()),w-4);
            int h=limit-y, total=lines.size()*10;
            descArea=new int[]{x,y,w,h};
            descMax=Math.max(0,total-h);
            descScroll=Math.max(0,Math.min(descScroll,descMax));
            g.fill(x,y-3,x+w,y-2,Theme.LINE);
            g.enableScissor(x,y,x+w,y+h);
            for(int i=0;i<lines.size();i++) {
                int ly=y+i*10-descScroll;
                if(ly>y-10 && ly<y+h) g.drawString(font,lines.get(i),x,ly,MUTED,false);
            }
            g.disableScissor();
            if(descMax>0) {
                int thumb=Math.max(10,h*h/total), ty=y+(int)Math.round((h-thumb)*(descScroll/(double)descMax));
                g.fill(x+w+3,y,x+w+4,y+h,Theme.LINE);
                g.fill(x+w+3,ty,x+w+4,ty+thumb,Theme.ACCENT);
            }
        }
    }
    /** The player bar: what is on the screen, its state, time, progress and the two toggles; the buttons are widgets. */
    private void drawPlayer(GuiGraphics g,VideoScreenBlockEntity screen,int mouseX,int mouseY) {
        String name=screen==null || screen.getCurrentVideoUrl().isBlank()?tr("none").getString():screen.getCurrentVideoTitle();
        var display=screen==null?null:ClientVideoManager.getInstance().getDisplay(screen.getBlockPos());
        boolean isPlaying=screen!=null && screen.isPlaying(), isStopped=screen==null || screen.isStopped();
        boolean unavailable=display!=null && display.isSourceUnavailable();
        int stateColor=unavailable?Theme.ERROR:isPlaying?Theme.ACCENT:isStopped?Theme.DIM:Theme.ACCENT_TEXT;
        int cardX=cardX(),cardY=cardY(),cardW=cardW(),tx=cardTextX();
        // Thumbnail: the poster of the release that is playing, when it is in the catalogue.
        var category=categoryOfCurrent(null);
        if(!compact()) {
        StarMenuPaint.round(g,cardX+6,cardY+5,24,34,3,Theme.WELL);
        var thumb=category==null?null:PosterCache.get(category.getPoster());
        if(thumb!=null && thumb.width()>0 && thumb.height()>0) {
            float scale=Math.min(24f/thumb.width(),34f/thumb.height());
            int w=Math.max(1,Math.round(thumb.width()*scale)), h=Math.max(1,Math.round(thumb.height()*scale));
            g.blit(thumb.location(),cardX+6+(24-w)/2,cardY+5+(34-h)/2,w,h,0,0,thumb.width(),thumb.height(),thumb.width(),thumb.height());
            StarMenuPaint.maskCorners(g,cardX+6+(24-w)/2,cardY+5+(34-h)/2,w,h,2,Theme.WELL);
        } else Icons.draw(g,Icons.PLAY,cardX+6+(24-Icons.SIZE)/2,cardY+5+(34-Icons.SIZE)/2,Theme.DIM);
        }
        long position=screen==null?0:screen.getPlaybackPositionMs();
        if(display!=null) {
            long mediaTime=display.getPlaybackTime();
            if(mediaTime>=0) position=mediaTime;
        }
        long duration=display==null?-1:display.getDuration();
        String time=formatTime(position)+" / "+(duration>0?formatTime(duration):"--:--");
        int timeWidth=font.width(time);
        g.drawString(font,font.plainSubstrByWidth(name,Math.max(1,cardX+cardW-8-timeWidth-12-tx)),tx,cardY+5,TEXT,false);
        g.drawString(font,time,cardX+cardW-8-timeWidth,cardY+5,MUTED,false);
        String state=unavailable?display.failureReason():tr(screen==null?"error.unloaded":isPlaying?"playing":isStopped?"stopped":"paused").getString();
        String stateLine=unavailable?state:(isPlaying?"▶ ":isStopped?"■ ":"❚❚ ")+state;
        if(!compact()) g.drawString(font,font.plainSubstrByWidth(stateLine,Math.max(1,cardW-160)),tx,cardY+18,stateColor,false);
        int barX=tx,barY=cardY+(compact()?16:30),barW=cardX+cardW-8-tx;
        boolean hoverBar=overBar(mouseX,mouseY) && canSeekOnBar();
        StarMenuPaint.round(g,barX,barY,barW,hoverBar?6:4,2,Theme.LINE);
        if(duration>0) {
            int filled=(int)(barW*Math.max(0,Math.min(1,position/(double)duration)));
            if(filled>0) StarMenuPaint.round(g,barX,barY,Math.max(3,filled),hoverBar?6:4,2,Theme.ACCENT);
            if(hoverBar) StarMenuPaint.round(g,barX+filled-3,barY-2,6,10,2,0xFFFFFFFF);
        }
        if(compact()) return;
        if(screen!=null && !screen.getCurrentVideoUrl().isBlank()) {
            chip(g,0,"Авто",screen.isAutoNext(),mouseX,mouseY);
            chip(g,1,"Повтор",screen.isRepeat(),mouseX,mouseY);
        }
        String right=rightText();
        if(right!=null) {
            int rightWidth=font.width(right);
            boolean hoverRight=overRight(mouseX,mouseY,right);
            int color=cancelShown()?Theme.WARN:GOLD;
            g.drawString(font,right,cardX+cardW-8-rightWidth,cardY+18,hoverRight?0xFFFFFFFF:color,false);
            if(hoverRight) g.fill(cardX+cardW-8-rightWidth,cardY+27,cardX+cardW-8,cardY+28,0xFFFFFFFF);
        }
    }
    @Override public boolean keyPressed(int key,int scan,int modifiers) {
        if(accessTab && construction && trustBox!=null && trustBox.isFocused() && key!=256) {
            if(key==257 || key==335) { addTrusted(); return true; }
            if(trustBox.keyPressed(key,scan,modifiers)) return true;
            if(key!=258) return true;
        }
        if(!construction && search!=null && search.isFocused() && key!=256) {
            if(key==257 || key==335) {if(view==View.SEARCH)requestSearch();return true;}
            if(search.keyPressed(key,scan,modifiers)) return true;
            if(key!=258) return true;
        }
        if(!(accessTab && construction && trustBox!=null && trustBox.isFocused()) && hotkey(key,modifiers)) return true;
        return super.keyPressed(key,scan,modifiers);
    }
    private static int volumeBeforeMute=100;
    /** Keyboard shortcuts while no text field has the focus (they are listed on the "?" button). */
    private boolean hotkey(int key,int modifiers) {
        boolean ctrl=(modifiers&2)!=0;
        var root=screen();
        var display=display();
        if(key==47 || ctrl && key==70) {   // "/" or Ctrl+F: the search field (the home tab's if this tab has none)
            if(search==null) switchView(View.SEARCH);
            if(search!=null) { setFocused(search); search.setFocused(true); }
            return true;
        }
        if(ctrl) return false;
        switch(key) {
            case 32, 75 -> { if(root!=null && !root.getCurrentVideoUrl().isBlank()) send(root.isPlaying()?"pause":"play"); }
            case 74 -> seek(-10_000);
            case 76 -> seek(10_000);
            case 263, 262, 265, 264 -> { return moveInGrid(key); }
            case 78 -> playNext();
            case 77 -> { if(display!=null) { int v=display.getVolume(); if(v>0) { volumeBeforeMute=v; display.setVolume(0); } else display.setVolume(Math.max(5,volumeBeforeMute)); } }
            case 45, 333 -> { if(display!=null) display.setVolume(Math.max(0,display.getVolume()-10)); }
            case 61, 334 -> { if(display!=null) display.setVolume(Math.min(200,display.getVolume()+10)); }
            case 266 -> scrollBy(-(listBottom()-gridTop));
            case 267 -> scrollBy(listBottom()-gridTop);
            case 268 -> scrollBy(-Integer.MAX_VALUE/2);
            case 269 -> scrollBy(Integer.MAX_VALUE/2);
            case 259 -> { if(!construction && detail()) back(); }
            case 49 -> goHome();
            case 50 -> { favoritesOnly=false; switchView(View.LIBRARY); }
            case 51 -> { favoritesOnly=true; switchView(View.LIBRARY); }
            case 52 -> { construction=true; accessTab=false; rebuildWidgets(); }
            case 53 -> { construction=true; accessTab=true; rebuildWidgets(); }
            default -> { return false; }
        }
        return true;
    }
    /** The list item that has the keyboard focus (-1: none); the widget showing it changes as the list scrolls. */
    private int focusItem=-1;
    /**
     * Arrow keys inside the list move by item (a row of the grid up or down), scrolling it so the item is in view. Outside
     * the list, or past its first row, they move between the other controls as everywhere in Minecraft (also Tab).
     */
    private boolean moveInGrid(int key) {
        if(construction) return false;
        int at=focusedItem();
        if(at<0 && key==264 && continueCards.contains(getFocused()) && !rows.isEmpty()) return focusOn(0);   // from "continue" down into the grid
        if(at>=0 && key==265 && at<Math.max(1,gridColumns) && !continueCards.isEmpty()) {           // from the first row up to "continue"
            focusItem=-1; page=0; setFocused(continueCards.get(Math.min(at,continueCards.size()-1))); return true;
        }
        if(at<0) {
            if(getFocused()!=null || rows.isEmpty() || key!=264) return false;   // nothing focused yet: Down enters the list
            return focusOn(0);
        }
        int cols=Math.max(1,gridColumns), target=switch(key) {
            case 263 -> at%cols==0 ? -1 : at-1;
            case 262 -> at%cols==cols-1 || at+1>=rows.size() ? -1 : at+1;
            case 265 -> at-cols;
            default -> Math.min(rows.size()-1,at+cols)==at ? -1 : Math.min(rows.size()-1,at+cols);
        };
        return target>=0 && target<rows.size() && focusOn(target);
    }
    private int focusedItem() {
        var focused=getFocused();
        for(int i=0;i<entries.size() && i<poolItem.length;i++) if(entries.get(i)==focused && entries.get(i).visible) return poolItem[i];
        return -1;
    }
    /** Scrolls the item into view and gives its widget the focus (again after each frame of the scroll animation). */
    private boolean focusOn(int item) {
        focusItem=item;
        int line=item/Math.max(1,gridColumns), top=headerH+line*pitchY, area=listBottom()-gridTop;
        if(top<page) page=top;
        else if(top+itemH>page+area) page=Math.min(maxScroll(),top+itemH-area);
        layoutEntries();
        return true;
    }
    private void scrollBy(int delta) {
        if(construction) return;
        page=(int)Math.max(0,Math.min(maxScroll(),(long)page+delta));
    }
    /** The episode after the one on the screen, in the same voice; starts it. */
    private void playNext() {
        Video[] current=new Video[1];
        Category category=categoryOfCurrent(current);
        if(category==null || category.getVideos()==null) return;
        Video next=NextEpisode.find(category.getVideos(),current[0].getUrl());
        if(next==null) return;
        select(next); send("play");
    }
    /** Chips on the release panel (team links, the team's other anime): where they are and what they do. */
    private final List<Object[]> infoChips=new ArrayList<>();
    private int lastMouseX, lastMouseY;
    /** Opens a team's page in the browser, after Minecraft's usual "open this link?" question. */
    private void openLink(String url) {
        if(minecraft==null || !url.startsWith("https://")) return;
        var back=this;
        minecraft.setScreen(new net.minecraft.client.gui.screens.ConfirmLinkScreen(ok->{
            if(ok) net.minecraft.Util.getPlatform().openUri(url);
            minecraft.setScreen(back);
        },url,true));
    }
    /** Home shows every anime this team voiced (from Mikai); "Головна" goes back to the recommendations. */
    /** "багатоголосий закадровий | UAMAX" → "UAMAX": AniUA sometimes puts the kind of voice-over before the team. */
    private static String teamPart(String dub) {
        if(dub==null) return "";
        int bar=dub.lastIndexOf('|');
        String team=bar>=0?dub.substring(bar+1).trim():dub.trim();
        return team.isEmpty()?dub.trim():team;
    }
    private static String teamKey(String dub) { return teamPart(dub).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}+]",""); }
    private static String slugOf(Category category) {
        return category!=null && category.getName()!=null && category.getName().startsWith("AniUA:") ? category.getName().substring("AniUA:".length()).trim() : "";
    }
    /** For the seasons list: "Скоро" / the premiere date when it is not out, "Без серій" when AniUA has none; "" otherwise or while asking. */
    private static String availability(String slug) {
        var info=ReleaseInfo.get(slug);
        if(info.loaded() && info.upcoming()) return info.start()>0 ? "Вихід "+info.premiere() : "Скоро";
        return Boolean.FALSE.equals(TeamDirectory.hasEpisodes(slug)) ? "Без серій" : "";
    }
    private boolean rolling;
    /** Mikai's dice: a random anime with Ukrainian episodes, opened like a clicked card. */
    private void randomAnime() {
        if(loading || rolling) return;
        rolling=true; status="Кидаю кубик…"; rebuildWidgets();
        TeamDirectory.random().thenAccept(slug->{ if(minecraft!=null) minecraft.execute(()->{
            rolling=false;
            if(minecraft.screen!=this) return;
            if(slug==null) { status="Не вдалося вибрати випадкове аніме. Спробуй ще раз."; rebuildWidgets(); return; }
            origin=View.SEARCH; searchPage=page; openForTeam=null; status="Завантажую випадкове аніме…";
            request("load",slug); rebuildWidgets();
        }); });
    }
    private String teamListLabel; private TeamLogos.Team teamListTeam, openForTeam;
    private void showTeamAnime(TeamLogos.Team team) {
        String label="Аніме команди · "+team.name();
        teamListLabel=label; teamListTeam=team;
        seasonsOf=label; view=View.SEARCH; origin=View.SEARCH; results=List.of(); recommendationsShown=false; page=0; construction=false;
        status="Завантажую аніме команди "+team.name()+"…"; loading=true;
        rebuildWidgets();
        TeamDirectory.anime(team.slug()).thenAccept(list->{ if(minecraft!=null) minecraft.execute(()->{
            if(!label.equals(seasonsOf)) return;
            loading=false; results=list; page=0;
            status=list.isEmpty()?"У Mikai немає аніме цієї команди.":"";
            rebuildWidgets();
        }); });
    }
    @Override public boolean mouseClicked(double mx,double my,int button) {
        if(button==0) for(var chip:infoChips) {
            int[] r=(int[])chip[0];
            if(mx>=r[0] && mx<r[0]+r[2] && my>=r[1] && my<r[1]+r[3]) { ((Runnable)chip[1]).run(); return true; }
        }
        if(button==0) {
            if(overBar(mx,my) && canSeekOnBar()) {
                seek((long)(barFraction(mx)*currentDuration())-currentPosition());
                return true;
            }
            var root=screen();
            if(root!=null && !root.getCurrentVideoUrl().isBlank()) {
                if((overChip(mx,my,0) || overChip(mx,my,1)) && guard()) return true;
                if(overChip(mx,my,0)) { Networking.INSTANCE.sendToServer(new PacketControlVideo(menu.getBlockEntity().getBlockPos(),"auto_next",root.isAutoNext()?0L:1L)); return true; }
                if(overChip(mx,my,1)) { Networking.INSTANCE.sendToServer(new PacketControlVideo(menu.getBlockEntity().getBlockPos(),"repeat",root.isRepeat()?0L:1L)); return true; }
            }
            String right=rightText();
            if(overRight(mx,my,right)) {
                var up=nextUp();
                if(up!=null) Networking.INSTANCE.sendToServer(new PacketCancelNext(up.pos()));
                else jumpToCurrent();
                return true;
            }
            if(categoryOfCurrent(null)!=null && my>=cardY()+3 && my<cardY()+14 && mx>=cardX()+6 && mx<cardX()+cardW()-8-font.width("00:00:00 / 00:00:00")) {
                jumpToCurrent();
                return true;
            }
        }
        if(!construction && !inList(mx,my)) {   // rows scrolled out of view are hidden by clipping, not by position: keep them from taking clicks
            var hidden=new ArrayList<Button>();
            for(var b:entries) if(b.visible) { b.visible=false; hidden.add(b); }
            for(var b:continueCards) if(b.visible) { b.visible=false; hidden.add(b); }
            try { return super.mouseClicked(mx,my,button); } finally { for(var b:hidden) b.visible=true; }
        }
        return super.mouseClicked(mx,my,button);
    }
    @Override public boolean mouseScrolled(double x,double y,double delta) {
        if(descArea!=null && x>=descArea[0] && x<descArea[0]+descArea[2]+6 && y>=descArea[1] && y<descArea[1]+descArea[3]) {
            descScroll=Math.max(0,Math.min(descMax,descScroll-(int)Math.round(delta*20)));
            return true;
        }
        if(!construction && inList(x,y)) {
            int step=Math.max(24,Math.min(60,pitchY*2/3));
            page=Math.max(0,Math.min(maxScroll(),page-(int)Math.round(delta*step)));
            return true;
        }
        return super.mouseScrolled(x,y,delta);
    }
    @Override public void removed() {
        saved=new Saved(view,origin,selected,voice,episode,results,query,libraryQuery,page,searchPage);
        poster.close();super.removed();
    }
    @Override public void render(GuiGraphics g,int mx,int my,float partialTick) {
        lastMouseX=mx; lastMouseY=my;
        long now=System.nanoTime();
        double dt=lastFrame==0?0:Math.min(0.1,(now-lastFrame)/1e9);
        lastFrame=now;
        if(!construction) {   // ease the list towards the scroll target
            scrollShown+=(page-scrollShown)*(1-Math.exp(-dt*14));
            if(Math.abs(page-scrollShown)<0.5) scrollShown=page;
            layoutEntries();
        }
        renderBackground(g);
        // The list is drawn on its own, clipped to its area, so rows slide in and out under the edges.
        var shown=new ArrayList<Button>();
        if(!construction) { for(var b:entries) if(b.visible) { b.visible=false; shown.add(b); } for(var b:continueCards) if(b.visible) { b.visible=false; shown.add(b); } }
        super.render(g,mx,my,partialTick);
        for(var b:shown) b.visible=true;
        if(!shown.isEmpty()) {
            boolean inside=inList(mx,my);
            g.enableScissor(leftPos+cx()-PAD,topPos+gridTop,leftPos+cr()+PAD,topPos+listBottom());
            for(var b:shown) b.render(g,inside?mx:-1000,inside?my:-1000,partialTick);
            g.disableScissor();
        }
        renderTooltip(g,mx,my);
        boolean hasVideo=screen()!=null && !screen().getCurrentVideoUrl().isBlank();
        if(overBar(mx,my) && canSeekOnBar())
            g.renderTooltip(font,Component.literal(formatTime((long)(barFraction(mx)*currentDuration()))+" — клік, щоб перемотати"),mx,my);
        else if(hasVideo && overChip(mx,my,0))
            g.renderTooltip(font,Component.literal("Автоперехід: після кінця серії сам запускати наступну"),mx,my);
        else if(hasVideo && overChip(mx,my,1))
            g.renderTooltip(font,Component.literal("Повтор: після кінця серії почати її знову"),mx,my);
        else if(categoryOfCurrent(null)!=null && my>=cardY()+3 && my<cardY()+14 && mx>=cardX()+6 && mx<cardX()+cardW()-110)
            g.renderTooltip(font,Component.literal("Перейти до списку серій цього відео"),mx,my);
        if(!construction && !detail() && view==View.LIBRARY && my>=topPos+cy0()+24 && my<=topPos+cy0()+38 && mx>=leftPos+cx() && mx<leftPos+cr()-(view==View.SEARCH?3*64:0))
            g.renderTooltip(font,font.split(Component.literal(status),300),mx,my);
        if(!construction && posterWidth()>0 && mx>=leftPos+cx() && mx<leftPos+cx()+posterHeight()*2/3 && my>=topPos+listTop() && my<topPos+listTop()+posterHeight()
                && poster.texture()==null) g.renderTooltip(font,Component.literal(poster.status()),mx,my);
        int viewersWidth=font.width("Глядачі: "+(viewerCount<0?"…":viewerCount));
        if(viewerCount>=0 && mx>=leftPos+imageWidth-34-viewersWidth && mx<leftPos+imageWidth-34
                && my>=topPos+5 && my<topPos+19) {
            String names=viewerNames.isEmpty()?"Ніхто не дивиться зараз.":String.join(", ",viewerNames);
            g.renderTooltip(font,font.split(Component.literal(names),240),mx,my);
        }
    }
}
