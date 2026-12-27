'use strict';
const {createApp,h}=Vue;
const paths={
  person:'M20 21a8 8 0 0 0-16 0M12 12a4.5 4.5 0 1 0 0-9 4.5 4.5 0 0 0 0 9Z',
  arrowUp:'M5 19 19 5 M5 5h14v14',arrow:'M4 12h16m-7-7 7 7-7 7',down:'m6 9 6 6 6-6',
  pin:'M20 10q0 6-8 12-8-6-8-12a8 8 0 1 1 16 0ZM15 10a3 3 0 1 0-6 0 3 3 0 0 0 6 0Z',
  calendar:'M5 5h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2ZM7 3v4m10-4v4M3 10h18m-14 5h3m4 0h3',
  time:'M21.5 12a9.5 9.5 0 1 1-19 0 9.5 9.5 0 1 1 19 0ZM12 6.5v6l4 2',
  refresh:'M20 10a8.3 8.3 0 1 0-2 8M20 4v6h-6',
  window:'M3 19V5q0-2 2-2h14q2 0 2 2v14M1 20h22M12 4v15M7 11l2-2m6 6 2-2',
  seat:'M5 12V6q0-3 3-3h8q3 0 3 3v6M4 12h16q2 0 2 2v1q0 2-2 2H4q-2 0-2-2v-1q0-2 2-2ZM6 17v4m12-4v4',
  door:'M4 21V5q0-2 2-2h12v18M2 21h20M13 12h1',
  tool:'M15 4a5 5 0 0 0-5 7L3 18a2.3 2.3 0 0 0 3 3l7-7a5.8 5.8 0 0 0 8-7l-4 4-4-4 4-4Z',
  zap:'M14 2 4 14h7l-1 8 10-12h-7z', x:'M6 6l12 12M6 18 18 6', check:'m4 12 5 5L20 6'
};
const app=createApp({
  data:()=>({
    cfg:null,user:null,page:'seats',error:'',loading:false,busy:false,revision:0,toast:'',toastTimer:0,
    rooms:{A:'静音区',B:'阅读区',C:'研习区'},room:'A',date:'',slot:1,seats:[],selected:null,
    byWindow:false,withPower:false,tab:0,bookings:[],bookState:{CANCELLED:'已取消',FINISHED:'已结束',ACTIVE:'已预约'},
    dialog:'',afterLogin:'none',register:false,form:{},warning:'',toCancel:null,receipt:null
  }),
  computed:{
    week(){
      if(!this.cfg)return [];
      const start=Date.parse(this.cfg.today+'T00:00:00Z');
      return Array.from({length:7},(_,i)=>{
        const day=new Date(start+i*86400000);
        return {iso:day.toISOString().slice(0,10),name:'周'+'日一二三四五六'[day.getUTCDay()],n:day.getUTCDate()};
      });
    },
    zoneSeats(){return this.seats.filter(s=>s.room===this.room)},
    available(){return this.zoneSeats.filter(s=>s.status==='FREE'&&this.match(s)).length},
    mineHere(){return this.seats.find(s=>s.status==='MINE')},
    picked(){return this.zoneSeats.find(s=>s.id===this.selected&&s.status==='FREE'&&this.match(s)&&!this.mineHere)}
  },
  methods:{
    async api(url,method='GET',body){
      let res;
      try {
        res=await fetch('/api/'+url,{method,cache:'no-store',credentials:'same-origin',signal:AbortSignal.timeout(12000),
          ...(body?{headers:{'Content-Type':'application/json'},body:JSON.stringify(body)}:{})});
      }catch{throw new Error('暂时无法连接拾座服务，请检查桌面启动程序。')}
      const info=res.status===204?null:await res.json();
      if(!res.ok){
        const err=new Error(info?.message||'请求未完成，请稍后重试');
        err.status=res.status;
        if(res.status===401)this.user=null;
        throw err;
      }
      return info;
    },
    async init(){
      this.error='';
      try{
        const cfg=await this.api('config');
        this.cfg=cfg;this.user=cfg.user;
        const first=cfg.slots.find(s=>!s.ended);
        this.date=this.week[first?0:1].iso;this.slot=first?.id||1;
        await this.loadSeats();
      }catch(e){this.error=e.message}
    },
    retry(){if(!this.cfg)return this.init();return this.page==='mine'?this.openMine():this.refresh(true)},
    async refresh(explicit=false){
      if(this.loading||this.busy||this.dialog)return;
      if(!this.cfg)return this.init();
      const rev=this.revision;
      try{
        const cfg=await this.api('config');
        if(rev!==this.revision||this.dialog||this.busy)return;
        this.cfg=cfg;this.user=cfg.user;
        if(this.page==='mine'){
          if(this.user)return this.loadMine();
          return this.openHome();
        }
        if(this.date<cfg.today||(this.date===cfg.today&&cfg.slots[this.slot-1].ended)){
          const first=cfg.slots.find(s=>!s.ended);
          this.slot=first?.id||1;this.date=this.week[first?0:1].iso;
          this.selected=null;this.notice('已切换到下一个开放时段');
        }
        if(await this.loadSeats(!explicit)&&explicit)this.notice('座位状态已更新');
      }catch(e){this.error=e.message}
    },
    async loadSeats(quiet=false){
      const ver=++this.revision;
      this.loading=!quiet;
      try{
        const data=await this.api('seats?date='+this.date+'&slot='+this.slot);
        if(ver!==this.revision||quiet&&this.dialog)return;
        this.seats=data;this.error='';
        if(this.selected&&!this.picked){
          this.selected=null;
          this.notice(this.mineHere?'这个时段已有预约':'该座位已被预约，请重新选择');
        }
        return true;
      }catch(e){if(ver===this.revision){this.error=e.message;this.seats=[];this.selected=null}}
      finally{if(ver===this.revision)this.loading=false}
    },
    setDate(iso){
      if(this.date===iso)return;
      this.date=iso;this.selected=null;
      if(iso===this.cfg.today&&this.cfg.slots[this.slot-1].ended)this.slot=this.cfg.slots.find(s=>!s.ended).id;
      this.loadSeats();
    },
    setSlot(id){if(this.slot!==id){this.slot=id;this.selected=null;this.loadSeats()}},
    setRoom(k){if(this.room!==k){this.room=k;this.selected=null}},
    clearInvalid(){if(!this.picked)this.selected=null},
    match(s){return (!this.byWindow||s.window)&&(!this.withPower||s.power)},
    canClick(s){return s.status==='MINE'||s.status==='FREE'&&this.match(s)},
    describe(s){
      const state={MINE:'我的预约',TAKEN:'已预约',DISABLED:'维护中',FREE:this.match(s)?'可选':'不符合筛选条件'};
      return [s.code,s.window?'靠窗':'室内',s.power?'有电源':'无电源',state[s.status]].join(' · ');
    },
    pick(s){
      if(s.status==='MINE')return this.openMine();
      if(this.mineHere)return this.notice('该时段已预约 '+this.mineHere.code+'，请先取消原预约');
      this.selected=this.selected===s.id?null:s.id;
    },
    slotText(id){const s=this.cfg.slots[id-1];return s.label+' '+s.start+'–'+s.end},
    notice(msg){clearTimeout(this.toastTimer);this.toast=msg;this.toastTimer=setTimeout(()=>this.toast='',3400)},
    show(name){
      this.warning='';this.dialog=name;
      this.$nextTick(()=>{if(!this.$refs.modal.open)this.$refs.modal.showModal()});
    },
    closeDialog(){if(!this.busy){this.dialog='';this.$refs.modal.close();this.form={}}},
    backdrop(e){if(e.target===this.$refs.modal)this.closeDialog()},
    openHome(){this.closeDialog();this.page='seats';this.loadSeats()},
    openLogin(next){
      this.form={username:'',nickname:'',password:''};this.register=false;
      this.afterLogin=next;this.show('auth');
    },
    async auth(demo){
      if(this.busy)return;
      this.busy=true;this.warning='';
      try{
        const {username,password,nickname}=this.form;
        const body=demo?{username:'student',password:'Study2027'}:this.register?{username,password,nickname}:{username,password};
        this.user=await this.api('auth/'+(this.register?'register':'login'),'POST',body);
        this.busy=false;this.closeDialog();
        if(this.afterLogin==='mine')return this.openMine();
        await this.loadSeats();
        if(this.afterLogin==='book'&&this.picked)this.startBooking();
        else if(this.afterLogin!=='book')this.notice('你好，'+this.user.nickname);
      }catch(e){this.warning=e.message}
      finally{this.busy=false}
    },
    async logout(){
      this.busy=true;
      try{
        await this.api('auth/logout','POST');
        this.busy=false;this.user=null;this.selected=null;this.bookings=[];this.openHome();this.notice('已退出登录');
      }catch(e){this.warning=e.message}finally{this.busy=false}
    },
    startBooking(){if(this.picked)this.user?this.show('confirm'):this.openLogin('book')},
    async book(){
      if(this.busy||!this.picked)return;
      this.busy=true;
      try{
        this.receipt=await this.api('bookings','POST',{seatId:this.selected,date:this.date,slot:this.slot});
        this.selected=null;this.show('success');await this.loadSeats();
      }catch(e){
        this.busy=false;this.closeDialog();
        if(e.status===401)return this.openLogin('book');
        this.selected=null;await this.loadSeats();this.notice(e.message);
      }finally{this.busy=false}
    },
    openMine(){
      if(!this.user)return this.openLogin('mine');
      this.closeDialog();this.tab=0;this.page='mine';this.selected=null;this.loadMine();
    },
    async loadMine(){
      const ver=++this.revision;
      this.loading=true;this.error='';
      try{const list=await this.api('bookings');if(ver===this.revision)this.bookings=list}
      catch(e){
        if(ver!==this.revision)return;
        this.bookings=[];
        if(e.status===401){this.openHome();this.openLogin('mine')}else this.error=e.message;
      }finally{if(ver===this.revision)this.loading=false}
    },
    listFor(tab){return this.bookings.filter(b=>(b.status==='ACTIVE')===(tab===0)).sort((a,b)=>tab?b.id-a.id:a.date.localeCompare(b.date)||a.slot-b.slot)},
    async cancelBooking(){
      if(this.busy)return;
      this.busy=true;
      try{await this.api('bookings/'+this.toCancel.id,'DELETE');this.notice('已取消预约，座位已释放')}
      catch(e){this.notice(e.message)}
      finally{this.busy=false;this.closeDialog();this.loadMine()}
    }
  },
  mounted(){
    if(location.protocol==='file:'){this.error='请双击项目文件夹中的「01 启动拾座.cmd」，由本机服务打开预约页面。';return}
    this.init();
    setInterval(()=>{if(!document.hidden&&this.page==='seats')this.refresh()},30000);
    document.addEventListener('visibilitychange',()=>{if(!document.hidden)this.refresh()});
  }
});
app.component('ico',{props:['name'],render(){return h('svg',{class:'ico',viewBox:'0 0 24 24',fill:this.name==='zap'?'currentColor':'none',stroke:'currentColor','stroke-width':1.85,'stroke-linecap':'round','stroke-linejoin':'round','aria-hidden':'true'},[h('path',{d:paths[this.name]})])}});
app.mount('#app');

