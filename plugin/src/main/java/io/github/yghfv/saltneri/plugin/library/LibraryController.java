package io.github.yghfv.saltneri.plugin.library;

import io.github.yghfv.saltneri.plugin.auth.*;
import io.github.yghfv.saltneri.plugin.net.PlatformResolutionController;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.*;
import static io.github.yghfv.saltneri.plugin.library.Catalog.*;
import static java.util.Map.entry;
import io.github.yghfv.saltneri.plugin.library.CatalogPaging.Window;

/** In-memory platform-local catalogs; account changes revoke every cached row capability. */
public final class LibraryController implements AutoCloseable {
    @FunctionalInterface public interface CoverLookup {
        java.net.URI resolve(AccountCredentials account, Query query, io.github.yghfv.saltneri.plugin.net.RequestScope request) throws java.io.IOException;
    }
    @FunctionalInterface public interface ItemCoverLookup {
        java.net.URI resolve(AccountCredentials account, Item item, io.github.yghfv.saltneri.plugin.net.RequestScope request) throws java.io.IOException;
    }
    public record Playlist(AccountPlatform platform, List<Item> items, AccountCredentials account) {
        public Playlist { items = List.copyOf(items); }
        @Override public String toString() { return "Playlist[private catalog]"; }
    }
    private record Contents(String title, List<Item> items) { }
    private record Location(Query query,String creator,String authorName,Sort sort,String filter,Contents contents,Window visible,int chunks,int limit) { }
    private final Function<AccountPlatform, AccountCredentials> accounts;
    private final CoverLookup coverLookup;
    private final ItemCoverLookup neteaseCoverLookup;
    private final Consumer<OnlinePlaybackController.Target> prepare;
    private final Runnable navigation;
    private final BooleanSupplier authorized;
    private final Map<AccountPlatform, State> states = new EnumMap<>(AccountPlatform.class);
    private AccountPlatform platform = AccountPlatform.NETEASE;
    private volatile int pageLimit=CatalogPaging.DEFAULT;
    private static final class State {
        final AccountPlatform platform;
        PlatformResolutionController<Query, Integer, Window> loader;
        PlatformResolutionController<Query, String, Contents> complete;
        CatalogPageCache cache;
        Query query;
        // The current window holds page metadata. Rows retain the full visible prefix in order.
        Window visible, delivered;
        int chunks=1,visibleChunks=1;
        boolean appending;
        String loadToken=UUID.randomUUID().toString();
        Contents contents;
        // Playback always uses the whole order. The displayed subset may change independently.
        List<Item> playbackOrder;
        List<Item> filteredItems;
        List<Item> radioPlayback=List.of();
        AccountCredentials account;
        int knownPages;
        long totalCount = -1;
        String creator = "", filter = "", error = "", title = "";
        Sort sort = Sort.DEFAULT;
        boolean fullMode, playPending, preserveWindow;
        volatile int completedPages, requestedPages;
        int resultPage=1;
        String authorName="";
        final Deque<Location> history=new ArrayDeque<>();
        final Map<String, Item> rows = new LinkedHashMap<>();
        // UI polls at 10 Hz. Format rows only when publishing a new catalog window.
        Map<?,?>[] rowStorage = new Map<?,?>[0];
        List<Map<?,?>> presentedRows=List.of();
        boolean onlyTracks;
        final LinkedHashMap<String,java.net.URI> resolvedCovers=new LinkedHashMap<>(32,0.75f,true);
        State(AccountPlatform platform) { this.platform = platform; }
        void clearContents() {
            complete.invalidate("");
            contents=null;
            playbackOrder=null;
            filteredItems=null;
        }
    }
    public LibraryController(Function<AccountPlatform, AccountCredentials> accounts, BooleanSupplier authorized,
                             Consumer<OnlinePlaybackController.Target> prepare, Runnable navigation) {
        this(accounts, authorized, prepare, navigation, Clock.systemUTC(), null);
    }
    public LibraryController(Function<AccountPlatform, AccountCredentials> accounts, BooleanSupplier authorized, Consumer<OnlinePlaybackController.Target> prepare,
                             Runnable navigation, Clock clock, Function<AccountCredentials, PlatformResolutionController.Resolver<Query, String, Page>> testLoader) {
        this(accounts, authorized, prepare, navigation, clock, testLoader, (account, query, request) -> new CatalogClient(account).collectionCover(query, request));
    }
    public LibraryController(Function<AccountPlatform, AccountCredentials> accounts, BooleanSupplier authorized, Consumer<OnlinePlaybackController.Target> prepare,
                             Runnable navigation, Clock clock, Function<AccountCredentials, PlatformResolutionController.Resolver<Query, String, Page>> testLoader, CoverLookup coverLookup) {
        this(accounts,authorized,prepare,navigation,clock,testLoader,coverLookup,
                testLoader==null?(account,item,request)->new CatalogClient(account).neteaseCover(item,request):(account,item,request)->null);
    }
    public LibraryController(Function<AccountPlatform, AccountCredentials> accounts, BooleanSupplier authorized, Consumer<OnlinePlaybackController.Target> prepare,
                             Runnable navigation, Clock clock, Function<AccountCredentials, PlatformResolutionController.Resolver<Query, String, Page>> testLoader,
                             CoverLookup coverLookup, ItemCoverLookup neteaseCoverLookup) {
        this.accounts = accounts; this.coverLookup = coverLookup; this.neteaseCoverLookup=neteaseCoverLookup; this.prepare = prepare; this.navigation = navigation; this.authorized = authorized;
        for (AccountPlatform p : AccountPlatform.values()) {
            State s = new State(p); states.put(p,s);
            s.cache = new CatalogPageCache(clock);
            Function<AccountCredentials, PlatformResolutionController.Resolver<Query, String, Page>> factory = account ->
                    testLoader == null ? (q,k,scope,r) -> new CatalogClient(account,clock,CatalogHttp::openPinned,s.cache.discovery,s.cache.sessions,s.cache.qqRecommendations,s.cache.appleHttp,s.cache.netRecommendations).kugouCache(s.cache.kugouCache).load(q,r) : testLoader.apply(account);
            // Catalog metadata has no signed audio URL; retain it until explicit refresh/account revocation.
            s.loader = new PlatformResolutionController<>("Catalog", account -> {
                var resolver = factory.apply(account);
                return (q,width,scope,r) -> CatalogPaging.load(q,width,r,next->s.cache.load(account,next,"read",scope,r,resolver),
                        first -> firstRows(s,q,account,r,first));
            }, () -> accounts.apply(p), authorized, clock,
                    page -> Instant.MAX, page -> "", CatalogFailure::diagnostic);
            s.complete = new PlatformResolutionController<>("Playlist", account -> (q,k,scope,r) -> {
                if(testLoader==null) {
                    var result=s.cache.all(account,q,r,()->new CatalogClient(account,clock,CatalogHttp::openPinned,s.cache.discovery,s.cache.sessions,s.cache.qqRecommendations,s.cache.appleHttp,s.cache.netRecommendations)
                            .loadAll(q,r,s.cache,(done,total)->{s.completedPages=done;s.requestedPages=total;}));
                    return new Contents(result.title(),result.items().stream().filter(i->i.enabled() && i.kind()==Kind.TRACK).toList());
                }
                var resolver = factory.apply(account); List<Item> all = new ArrayList<>(); Set<String> ids = new HashSet<>(); String title = "";
                for (int page = 1; page <= 500; page++) {
                    r.check(); Page result = resolver.resolve(new Query(q.platform(),q.view(),q.folder(),page,q.owner(),q.keyword(),false,Sort.DEFAULT,q.resource()),k,scope,r);
                    if(result.totalCount()>10000 || page==500 && result.totalCount()<0 && result.items().size()==20) throw new java.io.IOException("Playlist exceeds bounded catalog");
                    title = result.title();
                    for (Item item : result.items()) if (item.enabled() && item.kind() == Kind.TRACK && ids.add(item.target())) all.add(item);
                    if (!result.hasMore()) return new Contents(title,List.copyOf(all));
                }
                throw new java.io.IOException("Playlist exceeds 10000 entries; no partial queue submitted");
            }, () -> accounts.apply(p), authorized, clock, result -> Instant.MAX, result -> "", CatalogFailure::diagnostic, 180000);
        }
    }
    private State current() { return states.get(platform); }
    public synchronized void pageLimit(int value) {
        if(!Set.of(0,20,30,50,60,100).contains(value))throw new IllegalArgumentException("Invalid catalog page limit");
        if(pageLimit==value)return;
        pageLimit=value;
        for(State s:states.values()) {
            s.chunks=1;s.appending=false;s.playPending=false;s.radioPlayback=List.of();s.preserveWindow=false;s.loadToken=UUID.randomUUID().toString();
            if(s.query==null)continue;
            s.query=at(s.query,1);s.resultPage=1;
            if(s.contents!=null)showPage(s,false);
            else if(!s.fullMode)load(s,s.query);
            else {s.visible=null;s.delivered=null;clearRows(s);}
        }
    }
    public synchronized boolean enter(AccountPlatform destination) {
        return enter(destination,View.DISCOVER);
    }
    public synchronized boolean enter(AccountPlatform destination,View home) {
        if(home!=View.DISCOVER && home!=View.MINE && home!=View.SAVED)throw new IllegalArgumentException("Invalid platform home");
        if (!permitted()) throw new SecurityException("Catalog unavailable");
        State s = states.get(destination); refresh(s);
        if (s.query != null) return false;
        browse(destination,home); return true;
    }
    /** Overlap the configured home request with native UI installation, without selecting a page. */
    public synchronized void preloadHome(AccountPlatform destination,View home) {
        if(!permitted() || states.values().stream().anyMatch(s->s.query!=null))return;
        if(home!=View.DISCOVER && home!=View.MINE && home!=View.SAVED)throw new IllegalArgumentException("Invalid platform home");
        startWindow(states.get(destination),new Query(destination,home,0,1));
    }
    private State stateFor(String token) { for (State s : states.values()) if (s.rows.containsKey(token)) return s; return null; }
    public synchronized void browse(AccountPlatform platform, View view) {
        if (view == View.FOLDER || view == View.COLLECTION || view == View.SEARCH || view == View.AUDIO) throw new IllegalArgumentException("Use matching catalog action");
        this.platform = platform; current().history.clear(); current().authorName=""; reset(current()); load(current(),new Query(platform,view,0,1));
    }
    public synchronized void search(String keyword) {
        search(AccountPlatform.BILIBILI, keyword);
    }
    public synchronized void search(AccountPlatform destination, String keyword) {
        if (destination == AccountPlatform.BILIBILI) {
            // Pasted official space/audio links open the corresponding Bilibili catalog directly.
            try {
                var space = io.github.yghfv.saltneri.plugin.bilibili.BiliSpace.parse(keyword);
                platform = destination; current().history.clear(); current().authorName = "UP " + space.mid();
                reset(current()); load(current(), new Query(destination, View.AUTHOR_AUDIO, 0, 1, space.mid()));
                return;
            } catch (IllegalArgumentException notSpace) { /* Continue with direct audio and search parsing. */ }
            try {
                var target = io.github.yghfv.saltneri.plugin.bilibili.BiliTarget.parse(keyword);
                if (target.isAudio()) {
                    platform = destination; current().history.clear(); current().authorName = "";
                    reset(current()); load(current(), new Query(destination, View.AUDIO, 0, 1, 0, target.id()));
                    return;
                }
            } catch (IllegalArgumentException notAudio) { /* Ordinary search text is handled below. */ }
        }
        Query q = new Query(destination,View.SEARCH,0,1,0,keyword);
        platform = q.platform(); current().history.clear(); current().authorName=""; reset(current()); load(current(),q);
    }
    /** Explicit refresh preserves location/order but never resumes a previous play intent. */
    public synchronized void reload() {
        State s = current(); if (s.query == null) throw new IllegalStateException("No current catalog");
        s.cache.clear();
        s.resolvedCovers.clear();
        s.loader.invalidate(""); s.clearContents(); s.visible = null; s.delivered=null; clearRows(s);
        s.chunks=1;s.appending=false;s.loadToken=UUID.randomUUID().toString();
        s.playPending = false; s.preserveWindow = false; s.error = ""; s.knownPages = 0; s.totalCount = -1;
        s.radioPlayback=List.of();
        if (s.fullMode) {
            navigation.run(); s.resultPage=s.query.page(); s.account = accounts.apply(s.platform); s.complete.start(allQuery(s.query),"all");
        } else load(s,s.query);
    }
    private void reset(State s) {
        s.clearContents(); s.fullMode = false; s.playPending = false; s.preserveWindow = false;
        s.radioPlayback=List.of();
        s.knownPages = 0; s.totalCount = -1; s.creator = ""; s.filter = ""; s.sort = Sort.DEFAULT; s.error = ""; s.title="";
        s.completedPages=0; s.requestedPages=0;
        s.chunks=1;s.visibleChunks=1;s.appending=false;s.delivered=null;s.loadToken=UUID.randomUUID().toString();
    }
    private void load(State s, Query next) {
        navigation.run();
        startWindow(s,next);
    }
    private void startWindow(State s,Query next) {
        clearRows(s); s.visible = null; s.delivered=null; s.appending=false; s.chunks=1;s.visibleChunks=1;
        s.loadToken=UUID.randomUUID().toString();s.error = ""; s.query = next; s.account=accounts.apply(s.platform); s.loader.start(next,CatalogPaging.width(pageLimit));
    }
    private synchronized void firstRows(State s,Query query,AccountCredentials account,
                                        io.github.yghfv.saltneri.plugin.net.RequestScope request,Window first) {
        request.check();
        if(!query.equals(s.query) || account!=accounts.apply(s.platform) || s.fullMode || s.visible!=null)return;
        s.title=first.title();
        publish(s,first.items());
    }
    private static Query at(Query q, int page) { return new Query(q.platform(),q.view(),q.folder(),page,q.owner(),q.keyword(),q.reverse(),q.order(),q.resource()); }
    private static Query allQuery(Query q) {return new Query(q.platform(),q.view(),q.folder(),1,q.owner(),q.keyword(),false,Sort.DEFAULT,q.resource());}
    public synchronized void turn(int direction) {
        State s = current(); refresh(s);
        if(pageLimit==0)throw new IllegalStateException("Continuous catalog has no page buttons");
        if(s.fullMode && s.contents==null) return;
        if (s.visible == null || direction != -1 && direction != 1) throw new IllegalStateException("No current page");
        if (direction == 1 && !s.visible.hasMore() || direction == -1 && s.query.page() == 1) throw new IllegalArgumentException("No more pages");
        Query next = at(s.query,s.query.page()+direction);
        if (s.fullMode) { s.query = next; showPage(s,false); } else load(s,next);
    }
    public synchronized void loadMore(AccountPlatform destination,String token) {
        State s=states.get(destination);refresh(s);
        if(pageLimit!=0 || !s.loadToken.equals(token) || s.visible==null || !s.visible.hasMore() || s.appending || s.fullMode && s.contents==null)return;
        if(s.fullMode) {s.chunks++;showPage(s,true);}
        else {s.appending=true;s.error="";s.loader.start(at(s.query,s.chunks+1),CatalogPaging.CHUNK);}
    }
    public synchronized void choose(String token) {
        State s = stateFor(token); if (s == null) throw new IllegalStateException("Stale row"); refresh(s);
        Item item = s.rows.get(token); if (item == null || !item.enabled()) throw new IllegalStateException("Stale row"); platform = s.platform;
        if (item.kind() != Kind.TRACK) {
            remember(s); reset(s); s.totalCount = item.count(); s.creator = item.subtitle(); s.title=item.title();
            load(s,platform==AccountPlatform.NETEASE && item.target().startsWith("albums/")
                    ?new Query(platform,View.FOLDER,Long.parseLong(item.target().substring(7)),1,0,"",false,Sort.DEFAULT,item.target())
                    :platform==AccountPlatform.APPLEMUSIC || platform==AccountPlatform.KUGOU?new Query(platform,View.FOLDER,1,1,0,"",false,Sort.DEFAULT,item.target()):new Query(platform,item.kind() == Kind.COLLECTION ? View.COLLECTION : View.FOLDER,Long.parseLong(item.target()),1,item.owner()));
        } else prepare.accept(new OnlinePlaybackController.Target(platform,item.target()));
    }
    private void remember(State s) {
        if(s.query==null) return;
        if(s.history.size()>=16) s.history.removeFirst();
        Window visible=s.visible;
        if(pageLimit==0 && visible!=null && s.contents==null && s.visibleChunks>1) {
            visible=new Window(visible.title(),List.copyOf(s.rows.values()),visible.hasMore(),visible.totalPages(),visible.totalCount());
        }
        s.history.addLast(new Location(s.query,s.creator,s.authorName,s.contents==null?(s.query.reverse()?Sort.REVERSE:s.query.order()):s.sort,
                s.contents==null?"":s.filter,s.contents,visible,s.visibleChunks,pageLimit));
    }
    public synchronized void author(String token) {
        State s=stateFor(token); if(s==null) throw new IllegalStateException("Stale author"); refresh(s);
        Item row=s.rows.get(token);
        if(row==null || s.platform!=AccountPlatform.BILIBILI || row.owner()<=0) throw new IllegalStateException("Missing author identity");
        platform=s.platform; remember(s); reset(s); s.authorName=row.subtitle().isBlank()?"UP "+row.owner():row.subtitle();
        boolean audio = s.query!=null && s.query.view()==View.AUTHOR_AUDIO || row.target()!=null && row.target().matches("au[1-9][0-9]{0,18}");
        load(s,new Query(s.platform,audio?View.AUTHOR_AUDIO:View.AUTHOR_VIDEOS,0,1,row.owner()));
    }
    public synchronized void authorTab(boolean collections) {
        State s=current(); refresh(s);
        if(s.query==null || s.query.view()!=View.AUTHOR_VIDEOS && s.query.view()!=View.AUTHOR_COLLECTIONS && s.query.view()!=View.AUTHOR_AUDIO) throw new IllegalStateException("No author page");
        long owner=s.query.owner(); reset(s); load(s,new Query(s.platform,collections?View.AUTHOR_COLLECTIONS:View.AUTHOR_VIDEOS,0,1,owner));
    }
    public synchronized void authorAudio() {
        State s=current(); refresh(s);
        if(s.query==null || s.query.view()!=View.AUTHOR_VIDEOS && s.query.view()!=View.AUTHOR_COLLECTIONS && s.query.view()!=View.AUTHOR_AUDIO) throw new IllegalStateException("No author page");
        long owner=s.query.owner(); reset(s); load(s,new Query(s.platform,View.AUTHOR_AUDIO,0,1,owner));
    }
    public synchronized void back() {
        back(platform);
    }
    public synchronized boolean back(AccountPlatform destination) {
        State s=states.get(destination); refresh(s); if(s.history.isEmpty()) return false;
        platform=destination;
        Location previous=s.history.removeLast(); navigation.run(); reset(s); s.creator=previous.creator(); s.authorName=previous.authorName();
        s.sort=previous.sort(); s.filter=previous.filter(); s.query=previous.query();
        if(previous.limit()==pageLimit) {s.chunks=previous.chunks();s.visibleChunks=s.chunks;}
        if(previous.contents()!=null) {s.contents=previous.contents();s.fullMode=true;rebuild(s);}
        else if(pageLimit==0 && previous.limit()==0 && previous.visible()!=null) {
            s.loader.invalidate("");s.account=accounts.apply(s.platform);s.visible=previous.visible();
            s.title=s.visible.title();s.totalCount=s.visible.totalCount();s.knownPages=s.visible.totalPages();publish(s,s.visible.items());
        }
        else load(s,s.query);
        return true;
    }
    private PlatformResolutionController.Snapshot<?> refresh(State s) {
        if (!permitted() || s.account != accounts.apply(s.platform) || s.account != null && !s.account.isActive()) {
            invalidate(s); s.account = accounts.apply(s.platform);
        }
        var raw = s.loader.snapshot();
        if (s.fullMode) {
            var all = s.complete.snapshot();
            if (all.resolved()!=null && all.resolved() != s.contents) {
                s.contents = all.resolved();
                // Playback preparation must not republish visible row capabilities or reset scroll.
                if (!s.preserveWindow) { s.query=at(s.query,s.resultPage); rebuild(s); }
                s.preserveWindow=false;
            }
            if (all.failed()) {
                s.playPending = false;
                // Bulk failure must not strand a preserved, otherwise usable paginated catalog.
                if(s.visible!=null) { s.fullMode=false;s.chunks=s.visibleChunks; s.sort=s.query.reverse()?Sort.REVERSE:Sort.DEFAULT; s.filter=""; s.error=all.status(); s.complete.invalidate(""); }
            }
            return all;
        }
        Window page = raw.resolved();
        if(raw.failed() && s.visible==null && !s.rows.isEmpty())clearRows(s);
        if(s.appending && raw.failed())s.appending=false;
        if (page != null && page != s.delivered) {
            if (page.totalPages() > 0 && s.query.page() > page.totalPages()) {
                // A refreshed catalog can shrink; fetch its last page rather than publishing 2/1.
                load(s,at(s.query,page.totalPages())); return s.loader.snapshot();
            }
            boolean append=s.appending;
            boolean preview=s.visible==null && !s.rows.isEmpty();
            s.delivered=page;s.appending=false;
            if(append) s.chunks++;
            s.visible=page;
            s.visibleChunks=s.chunks;
            s.loadToken=UUID.randomUUID().toString();
            s.title=page.title();
            if (page.totalPages() > 0) s.knownPages = page.totalPages();
            else if (!page.hasMore()) s.knownPages = s.query.page();
            if (page.totalCount() >= 0) s.totalCount = page.totalCount();
            if(append) publish(s,page.items(),Publication.APPEND);
            else publish(s,page.items(),preview ? Publication.RECONCILE : Publication.REPLACE);
        }
        return raw;
    }
    private boolean permitted() { try { return authorized.getAsBoolean(); } catch (RuntimeException error) { return false; } }
    private enum Publication { REPLACE, RECONCILE, APPEND }
    private void publish(State s, List<Item> items) {
        publish(s,items,Publication.REPLACE);
    }
    private void publish(State s,List<Item> items,Publication mode) {
        // Only a preview or a switch from remote pages to play-all needs a row-by-row comparison.
        List<Map.Entry<String,Item>> old=mode==Publication.RECONCILE ? new ArrayList<>(s.rows.entrySet()) : List.of();
        var previous=s.presentedRows;
        if(mode!=Publication.APPEND) clearRows(s);
        // A pasted space link has no display name until the first audio row or card response arrives.
        if(s.query!=null && s.query.view()==View.AUTHOR_AUDIO && s.authorName.equals("UP "+s.query.owner())) {
            for(Item item:items) if(item.enabled() && !item.subtitle().isBlank() && !item.subtitle().equals("Bilibili")) { s.authorName=item.subtitle(); break; }
        }
        // Published prefixes are immutable. Only write beyond them, and detach storage on reset.
        int size=s.presentedRows.size();
        int required=size+items.size();
        if(required>s.rowStorage.length) {
            s.rowStorage=Arrays.copyOf(s.rowStorage,Math.max(required,s.rowStorage.length*2));
        }
        boolean onlyTracks=s.rows.isEmpty() || s.onlyTracks;
        int index=0;
        for(Item item:items) {
            if(!item.enabled()) continue;
            if(index<old.size() && old.get(index).getValue().equals(item)) {
                var row=old.get(index);
                s.rows.put(row.getKey(),row.getValue());
                s.rowStorage[size++]=previous.get(index);
            } else {
                String token=UUID.randomUUID().toString();
                s.rowStorage[size++]=presentRow(s,token,item);
                s.rows.put(token,item);
            }
            onlyTracks &= item.kind()==Kind.TRACK;
            index++;
        }
        s.presentedRows=Collections.unmodifiableList(Arrays.asList(s.rowStorage).subList(0,size));
        s.onlyTracks=onlyTracks && size>0;
    }
    private static void clearRows(State s) {
        s.rows.clear();
        s.presentedRows=List.of();
        s.rowStorage=new Map<?,?>[0];
        s.onlyTracks=false;
        s.filteredItems=null;
    }
    private static Map<String,Object> presentRow(State s,String token,Item item) {
        boolean track=item.kind()==Kind.TRACK;
        boolean bili=s.platform==AccountPlatform.BILIBILI;
        String subtitle=item.subtitle();
        if(subtitle.isEmpty()) {
            subtitle=switch(s.query.view()) {
                case AUTHOR_VIDEOS, AUTHOR_COLLECTIONS, AUTHOR_AUDIO -> s.authorName;
                default -> s.creator;
            };
        }
        return Map.ofEntries(
                entry("token",token), entry("kind",item.kind().name()), entry("title",item.title()),
                entry("album",s.platform==AccountPlatform.NETEASE && item.kind()==Kind.FOLDER && item.target().startsWith("albums/")),
                entry("subtitle",subtitle), entry("count",item.count()), entry("enabled",item.enabled()),
                entry("author",bili && item.owner()>0),
                entry("audio",bili && track && item.target().matches("au[1-9][0-9]{0,18}")),
                entry("collection",""), entry("updated",Catalog.updated(item.updatedAt())),
                entry("playCount",Catalog.plays(item.playCount())), entry("duration",track?Catalog.duration(item.count()):""));
    }
    private static void sortItems(List<Item> items, Sort order) {
        switch (order) {
            case DEFAULT -> { }
            case REVERSE -> Collections.reverse(items);
            case TITLE -> items.sort(Comparator.comparing(Item::title,String.CASE_INSENSITIVE_ORDER));
            case ARTIST -> items.sort(Comparator.comparing(Item::subtitle,String.CASE_INSENSITIVE_ORDER));
            case DURATION -> items.sort(Comparator.comparingLong(Item::count));
            // Missing counts (-1) follow real zeroes; stable sort preserves upstream ties.
            case PLAY_COUNT -> items.sort(Comparator.comparingLong(Item::playCount).reversed());
        }
    }
    private List<Item> playbackOrder(State s) {
        if(s.playbackOrder!=null) return s.playbackOrder;
        var source=s.contents.items();
        if(s.sort==Sort.DEFAULT && (s.query.view()!=View.COLLECTION || s.creator.isBlank())) {
            s.playbackOrder=source;
        } else {
            var items=new ArrayList<Item>(source.size());
            for(Item item:source) items.add(withAuthor(s,item));
            sortItems(items,s.sort);
            s.playbackOrder=items;
        }
        return s.playbackOrder;
    }
    private List<Item> filteredItems(State s) {
        if(s.filter.isEmpty()) return playbackOrder(s);
        String needle=s.filter.toLowerCase(Locale.ROOT);
        boolean wholeCharacters=!Character.isLowSurrogate(needle.charAt(0))
                && !Character.isHighSurrogate(needle.charAt(needle.length()-1));
        boolean hasOrder=s.playbackOrder!=null;
        var source=hasOrder ? s.playbackOrder : s.contents.items();
        var result=new ArrayList<Item>(source.size());
        var search=new StringBuilder();
        for(Item raw:source) {
            var item=hasOrder ? raw : withAuthor(s,raw);
            if(wholeCharacters && (item.title().contains(needle) || item.subtitle().contains(needle))
                    || matches(item,needle,search)) result.add(item);
        }
        // A new sort with a restrictive filter only needs to order the matching tracks.
        if(!hasOrder) sortItems(result,s.sort);
        if(result.size()!=source.size()) return result;
        if(!hasOrder) s.playbackOrder=result;
        return s.playbackOrder;
    }
    private static boolean matches(Item item, String needle, StringBuilder search) {
        String title=item.title(), artist=item.subtitle();
        // Keep the separating space searchable, using one scratch buffer for the entire list.
        search.setLength(0);
        search.append(title).append(' ').append(artist);
        for(int i=0;i<search.length();i++) {
            char c=search.charAt(i);
            if(c<128) {
                if(c>='A' && c<='Z') search.setCharAt(i,(char)(c+'a'-'A'));
                continue;
            }
            if(c>='\u4e00' && c<='\u9fff') continue;
            // Locale.ROOT handles final sigma, expanding dotted I and supplementary characters.
            if(c=='\u03a3' || c=='\u0130' || Character.isSurrogate(c))
                return (title+" "+artist).toLowerCase(Locale.ROOT).contains(needle);
            search.setCharAt(i,Character.toLowerCase(c));
        }
        return search.indexOf(needle)>=0;
    }
    private Item withAuthor(State s,Item item) {
        if(s.platform!=AccountPlatform.BILIBILI || s.query==null || s.query.view()!=View.COLLECTION || !item.subtitle().isBlank() || s.creator.isBlank()) return item;
        return new Item(item.kind(),item.target(),item.title(),s.creator,item.count(),item.enabled(),item.cover(),item.owner(),item.playCount(),item.updatedAt());
    }
    private void rebuild(State s) {
        s.filteredItems=null;
        showPage(s,false);
    }
    private void showPage(State s,boolean append) {
        List<Item> items=s.filteredItems==null?filteredItems(s):s.filteredItems;
        int width=CatalogPaging.width(pageLimit);
        s.knownPages=Math.max(1,(items.size()+width-1)/width);
        int page=pageLimit==0?1:Math.min(s.query.page(),s.knownPages);
        // The first append after play-all can replace a remote window with a different prefix.
        boolean incremental=append && s.filteredItems!=null;
        s.query=at(s.query,page);
        int from=incremental?s.rows.size():(page-1)*width;
        int to=Math.min(pageLimit==0?s.chunks*width:from+width,items.size());
        s.visible=new Window(s.contents.title(),items.subList(from,to),to<items.size(),s.knownPages,s.contents.items().size());
        s.visibleChunks=s.chunks;
        s.loadToken=UUID.randomUUID().toString();s.title=s.contents.title();
        if(s.totalCount<0) s.totalCount=s.contents.items().size();
        if(incremental) publish(s,s.visible.items(),Publication.APPEND);
        else publish(s,s.visible.items(),append ? Publication.RECONCILE : Publication.REPLACE);
        s.filteredItems=items;
    }
    private void requireFolder(State s) {
        refresh(s); if (s.query == null || s.query.view()!=View.FOLDER && s.query.view()!=View.COLLECTION) throw new IllegalStateException("Open a playlist first");
    }
    private boolean canPlayAll(State s) {
        return s.query!=null && (s.query.view()==View.FOLDER || s.query.view()==View.COLLECTION
                || s.onlyTracks);
    }
    private void complete(State s) {
        s.error="";
        if(!s.fullMode && s.visible!=null && s.query.page()==1 && !s.visible.hasMore()) {
            var items=new ArrayList<>(s.rows.values().stream().filter(i->i.kind()==Kind.TRACK).toList());
            if(s.query.reverse()) Collections.reverse(items);
            s.contents=new Contents(s.title,List.copyOf(items));
            s.fullMode=true; return;
        }
        if (!s.fullMode) { s.loader.invalidate("");s.appending=false;s.fullMode=true; s.completedPages=0; s.requestedPages=0; s.complete.start(allQuery(s.query),"all"); }
        else if (s.complete.snapshot().failed()) s.complete.start(allQuery(s.query),"all");
    }
    public synchronized void filter(String keyword) {
        State s=current(); requireFolder(s); String value=keyword.strip();
        if (value.length()>100 || value.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Invalid filter");
        s.filter=value;s.chunks=1;s.preserveWindow=false;s.resultPage=1; complete(s); if(s.contents!=null) {s.query=at(s.query,1);rebuild(s);}
    }
    public synchronized void sort(Sort order) {
        State s=current(); refresh(s); Objects.requireNonNull(order);
        if(s.query!=null && (s.query.view()==View.AUTHOR_VIDEOS || s.query.view()==View.AUTHOR_AUDIO)) {
            if(order!=Sort.DEFAULT && order!=Sort.REVERSE && order!=Sort.PLAY_COUNT) throw new IllegalArgumentException("Unsupported author order");
            if(s.sort==order && s.error.isEmpty() && !s.loader.snapshot().failed()) return;
            s.clearContents();s.fullMode=false;s.playPending=false;s.preserveWindow=false;
            s.sort=order;
            load(s,new Query(s.platform,s.query.view(),0,1,s.query.owner(),"",order==Sort.REVERSE,order==Sort.PLAY_COUNT?order:Sort.DEFAULT));
            return;
        }
        requireFolder(s);
        if(s.sort==order && s.error.isEmpty() && !s.complete.snapshot().failed()) return;
        s.sort=order;s.playbackOrder=null;s.preserveWindow=false;s.resultPage=1;
        s.chunks=1;
        if(s.platform==AccountPlatform.BILIBILI && s.query.view()==View.COLLECTION && s.contents==null && s.filter.isEmpty()
                && (order==Sort.DEFAULT || order==Sort.REVERSE)) {
            s.complete.invalidate("");s.fullMode=false;s.playPending=false;
            load(s,new Query(s.platform,View.COLLECTION,s.query.folder(),1,s.query.owner(),"",order==Sort.REVERSE)); return;
        }
        complete(s); if(s.contents!=null) {s.query=at(s.query,1);rebuild(s);}
    }
    public synchronized void requestPlaylist() {
        State s=current(); refresh(s);
        if(!canPlayAll(s)) throw new IllegalStateException("Open a track list first");
        s.playPending=true; s.error="";
        // Radio is an open-ended stream: play the loaded batch without fetching future recommendations.
        if(s.query.view()==View.PERSONAL_RADIO) {
            var unique=new LinkedHashMap<String,Item>();
            s.rows.values().forEach(i->unique.putIfAbsent(i.target(),i));
            s.radioPlayback=List.copyOf(unique.values());return;
        }
        if(!s.fullMode) {s.preserveWindow=s.visible!=null;s.resultPage=s.query.page();}
        complete(s);
    }
    public synchronized void cancelPendingPlayback() { for(State s:states.values()) {s.playPending=false;s.radioPlayback=List.of();} }
    public synchronized Playlist takePlaylist() {
        State s=current(); refresh(s); if(!s.playPending) return null;
        boolean radio=s.query!=null && s.query.view()==View.PERSONAL_RADIO;
        if(!radio && s.contents==null) return null; s.playPending=false;
        if(accounts.apply(s.platform)!=s.account || s.account!=null && !s.account.isActive()) { invalidate(s); return null; }
        // Play means the whole collection in the selected order, not only the current page/filter.
        List<Item> items=radio?s.radioPlayback:playbackOrder(s);s.radioPlayback=List.of();
        if(items.isEmpty()) { s.error="\u5408\u96c6\u4e2d\u6ca1\u6709\u53ef\u64ad\u653e\u5185\u5bb9"; return null; }
        var playlist=new Playlist(s.platform,items,s.account);
        if(!radio) {
            // Freeze the order once at the handoff to the playback worker.
            s.playbackOrder=playlist.items();
            if(s.filteredItems==items) s.filteredItems=playlist.items();
        }
        return playlist;
    }
    public synchronized Map<String,Object> snapshot(AccountPlatform p) { platform=p; return snapshot(); }
    public synchronized Map<String,Object> snapshot() {
        State s=current(); var status=refresh(s);
        Map<String,Object> result=new HashMap<>(); result.put("status",status.status()); result.put("title",s.title);
        result.put("platform",platform.name()); result.put("view",s.query==null ? "" : s.query.view().name()); result.put("page",s.query==null ? 1 : s.query.page());
        result.put("more",s.visible!=null && s.visible.hasMore()); result.put("items",s.presentedRows); result.put("error",!s.error.isEmpty()?s.error:status.failed()?status.status():"");
        result.put("loaded",s.visible!=null); result.put("totalPages",s.knownPages); result.put("totalCount",s.totalCount); result.put("filter",s.filter); result.put("sort",s.sort.name());
        result.put("canPlayAll",canPlayAll(s));
        result.put("loadingAll",s.fullMode && s.contents==null && !status.failed());
        result.put("loadProgress",s.completedPages+"/"+(s.requestedPages>0?s.requestedPages:"?"));
        result.put("pageLimit",pageLimit);result.put("infinite",pageLimit==0);result.put("loadingMore",s.appending);
        result.put("loadToken",s.loadToken);
        result.put("back",!s.history.isEmpty()); result.put("authorName",s.authorName); return Map.copyOf(result);
    }
    public synchronized java.net.URI cover(String token) {
        State s = stateFor(token); if (s == null) return null; refresh(s); Item item = s.rows.get(token);
        return item == null ? null : s.resolvedCovers.getOrDefault(coverKey(item),item.cover());
    }
    private static String coverKey(Item item) {return item.kind()+":"+item.target()+":"+item.owner();}
    public java.net.URI resolveCover(String token, io.github.yghfv.saltneri.plugin.net.RequestScope request) throws java.io.IOException {
        return resolveCover(token, request, false);
    }
    public java.net.URI resolveCover(String token, io.github.yghfv.saltneri.plugin.net.RequestScope request, boolean fallback) throws java.io.IOException {
        Item item; AccountCredentials account; Query collection; AccountPlatform platform;
        synchronized (this) {
            State s = stateFor(token); if (s == null) return null; refresh(s); item = s.rows.get(token);
            if (item == null) return null;
            if(!fallback && s.resolvedCovers.containsKey(coverKey(item))) return s.resolvedCovers.get(coverKey(item));
            if (item.cover() != null && !fallback) return item.cover();
            if (fallback && item.cover() == null) return null;
            platform=s.platform;
            if(platform==AccountPlatform.QQMUSIC || platform==AccountPlatform.APPLEMUSIC || platform==AccountPlatform.KUGOU) return null;
            if(platform==AccountPlatform.BILIBILI && (item.kind()!=Kind.COLLECTION || item.owner()<=0)) return null;
            if(platform==AccountPlatform.NETEASE && item.kind()!=Kind.TRACK && item.kind()!=Kind.FOLDER) return null;
            account = accounts.apply(s.platform);
            collection = platform==AccountPlatform.BILIBILI?new Query(s.platform, View.COLLECTION, Long.parseLong(item.target()), 1, item.owner()):null;
        }
        // Network work must not hold the UI/catalog monitor. The row token also fences account changes.
        request.check();
        java.net.URI cover = platform==AccountPlatform.NETEASE?neteaseCoverLookup.resolve(account,item,request):coverLookup.resolve(account, collection, request);
        request.check();
        synchronized (this) {
            State s = states.get(platform); refresh(s);
            if(s.rows.get(token)!=item || accounts.apply(platform)!=account) return null;
            if(cover!=null) {
                s.resolvedCovers.put(coverKey(item),cover);
                while(s.resolvedCovers.size()>256)s.resolvedCovers.pollFirstEntry();
            }
            return cover;
        }
    }
    public synchronized void playRow(String token, Consumer<OnlinePlaybackController.Target> play) {
        State s = stateFor(token); if (s == null) throw new IllegalStateException("Stale row"); refresh(s); Item item = s.rows.get(token);
        if (item == null || !item.enabled() || item.kind() != Kind.TRACK) throw new IllegalStateException("Stale or unsupported track");
        play.accept(new OnlinePlaybackController.Target(s.platform, item.target()));
    }
    public synchronized void saveRow(String token,java.util.function.BiConsumer<OnlinePlaybackController.Target,Item> save) {
        playRow(token,target->{State s=stateFor(token);save.accept(target,withAuthor(s,s.rows.get(token)));});
    }
    public record Selection(AccountPlatform platform,Item item,AccountCredentials account) { }
    public synchronized Selection selection(String token) {
        State s=stateFor(token);if(s==null)throw new IllegalStateException("Stale row");
        refresh(s);Item item=s.rows.get(token);
        if(item==null || !item.enabled())throw new IllegalStateException("Stale row");
        return new Selection(s.platform,withAuthor(s,item),s.account);
    }
    public synchronized void requestPlaylist(String token) {
        Selection selection=selection(token);
        if(selection.item().kind()==Kind.TRACK)throw new IllegalArgumentException("Select a playlist");
        choose(token);requestPlaylist();
    }
    public synchronized void playlistsChanged(AccountPlatform changed) {
        State s=states.get(changed);s.cache.clear();
        s.history.clear();
        if(s.query!=null && (s.query.view()==View.MINE || s.query.view()==View.SAVED))load(s,s.query);
    }
    public synchronized boolean currentRow(String token) { State s = stateFor(token); if (s == null) return false; refresh(s); return s.rows.containsKey(token); }
    private void invalidate(State s) { s.cache.clear(); s.resolvedCovers.clear(); reset(s); s.history.clear(); s.authorName=""; clearRows(s); s.visible=null; s.query=null; s.loader.invalidate(""); }
    public synchronized void accountChanged(AccountPlatform changed) {
        State s=states.get(changed);
        invalidate(s);
        s.account=accounts.apply(changed);
        s.cache.restoredLogin(s.account);
        if(platform==changed) navigation.run();
    }
    public synchronized void invalidate() { states.values().forEach(this::invalidate); navigation.run(); }
    @Override public synchronized void close() { invalidate(); for(State s:states.values()) { s.loader.close(); s.complete.close(); } }
}
