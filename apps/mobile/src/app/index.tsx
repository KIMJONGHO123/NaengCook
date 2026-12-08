import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  Image, KeyboardAvoidingView, Platform, Pressable, ScrollView, StatusBar,
  StyleSheet, Switch, Text, TextInput, View,
} from 'react-native';
import { SafeAreaProvider, SafeAreaView } from 'react-native-safe-area-context';
import * as ImagePicker from 'expo-image-picker';
import { ingredientIcon } from '../lib/ingredientIcon';
import { fridgeApi, isApiEnabled, storageDaysOf, type IngredientInput, type IngredientMaster, type RecipeResponse, type RecognizeKind, type StorageDays } from '../lib/fridgeApi';

const kakaoNativeAppKey = process.env.EXPO_PUBLIC_KAKAO_NATIVE_APP_KEY ?? '';

const C = {
  bg:'#F4F7FB', surface:'#FFFFFF', blue:'#2763DC', dark:'#163E87',
  pale:'#E7EFFC', ink:'#14253F', muted:'#66758A', border:'#E0E7F0',
  red:'#B84343', redBg:'#FFF0EF', green:'#237D58',
};
type Storage = '냉장' | '냉동' | '실온';
type Tab = 'home' | 'scan' | 'fridge' | 'recipes' | 'my';
type Account = { id:string; password?:string; name:string; token?:string };
type Item = { id:string; name:string; quantity:number; unit:string; bought:string; expiry:string; storage:Storage; category?:string|null };
type Recipe = { id:string; name:string; emoji:string; mins:number; ingredients:string[]; steps:string[]; server?:RecipeResponse };
type Draft = Omit<Item,'quantity'> & { quantity:string };
// days: 기준 재료의 보관 방법별 기본 보관일. 있으면 보관 위치를 바꿀 때 소비기한을 다시 계산한다(직접 고친 날짜는 유지).
type ItemDraft = Draft & { shoppingName?:string; days?:StorageDays; expiryEdited?:boolean };
type ScanRow = Draft & { selected:boolean; rawText?:string; suggestion?:string; matched?:boolean; expiryEdited?:boolean; days?:StorageDays };
const live = isApiEnabled();
const recipeArt: Record<string, number> = {
  tomato: require('../assets/fridge/tomato.png'),
  tofu: require('../assets/fridge/tofu.png'),
  toast: require('../assets/fridge/toast.png'),
  rice: require('../assets/fridge/rice.png'),
};
const DEMO: Account = { id:'demo', password:'1234', name:'데모 사용자' };
const LOCATIONS: Storage[] = ['냉장','냉동','실온'];
const TABS: { id:Tab; title:string; icon:string }[] = [
  {id:'home',title:'홈',icon:'⌂'}, {id:'fridge',title:'냉장고',icon:'▣'}, {id:'scan',title:'촬영',icon:'◎'},
  {id:'recipes',title:'추천',icon:'✦'}, {id:'my',title:'마이',icon:'☺'},
];
const date = (offset=0) => {
  const d = new Date(); d.setDate(d.getDate()+offset);
  return [d.getFullYear(),String(d.getMonth()+1).padStart(2,'0'),String(d.getDate()).padStart(2,'0')].join('-');
};
const dayNumber = (s:string) => Date.parse(s+'T00:00:00Z')/86400000;
const expiryFor = (days:StorageDays, storage:Storage) => { const n=days[storage]; return n==null ? '' : date(n); };
const remaining = (item:Item) => dayNumber(item.expiry)-dayNumber(date());
const validDate = (s:string) => /^\d{4}-\d{2}-\d{2}$/.test(s) && Number.isFinite(dayNumber(s)) && new Date(s+'T00:00:00Z').toISOString().slice(0,10)===s;
const expiryText = (item:Item) => remaining(item)<0 ? '기한 '+Math.abs(remaining(item))+'일 지남' : remaining(item)===0 ? '오늘까지' : 'D-'+remaining(item);
const normalize = (name:string) => name.trim()==='계란' ? '달걀' : name.trim();
const icon = (item:Item) => ingredientIcon(normalize(item.name), item.category);
const seed = ():Item[] => [
  {id:'egg',name:'달걀',quantity:6,unit:'개',bought:date(-2),expiry:date(7),storage:'냉장'},
  {id:'tomato',name:'토마토',quantity:3,unit:'개',bought:date(-3),expiry:date(2),storage:'냉장'},
  {id:'tofu',name:'두부',quantity:1,unit:'모',bought:date(-3),expiry:date(1),storage:'냉장'},
  {id:'onion',name:'대파',quantity:2,unit:'대',bought:date(-2),expiry:date(5),storage:'냉장'},
  {id:'milk',name:'우유',quantity:1,unit:'팩',bought:date(-1),expiry:date(9),storage:'냉장'},
  {id:'mushroom',name:'버섯',quantity:1,unit:'팩',bought:date(-1),expiry:date(4),storage:'냉장'},
  {id:'bread',name:'식빵',quantity:1,unit:'봉',bought:date(-2),expiry:date(12),storage:'냉동'},
];
const RECIPES:Recipe[] = [
  {id:'tomato',name:'토마토 달걀볶음',emoji:'🍳',mins:15,ingredients:['토마토','달걀'],steps:['토마토를 한입 크기로 썰어요.','달걀을 풀어서 팬에 부드럽게 익혀요.','토마토를 볶고 달걀과 섞어 간을 맞춰요.']},
  {id:'tofu',name:'버섯두부찌개',emoji:'🍲',mins:25,ingredients:['버섯','두부','대파'],steps:['두부와 버섯, 대파를 씻고 손질해요.','냄비에 육수와 준비한 재료를 넣어요.','충분히 끓여 기호에 맞게 간을 맞춰요.']},
  {id:'toast',name:'치즈 달걀 토스트',emoji:'🥪',mins:10,ingredients:['식빵','치즈','달걀'],steps:['식빵을 구워요.','달걀을 익히고 치즈를 올려요.','식빵에 재료를 넣어 완성해요.']},
  {id:'rice',name:'대파 달걀볶음밥',emoji:'🍚',mins:15,ingredients:['밥','대파','달걀'],steps:['대파를 송송 썰어요.','팬에 대파와 달걀을 익혀요.','밥을 넣고 볶아 간을 맞춰요.']},
];
const fresh = (item:Item) => remaining(item)>=0 && item.quantity>0;
const missing = (r:Recipe,items:Item[]) => r.server?.missingIngredients ?? r.ingredients.filter(n=>!items.some(i=>normalize(i.name)===n && fresh(i)));
const match = (r:Recipe,items:Item[]) => r.server?.matchPercent ?? Math.round(100*(r.ingredients.length-missing(r,items).length)/r.ingredients.length);
const expiringIngredients = (r:Recipe,items:Item[]) => r.server?.expiringIngredients ?? r.ingredients.filter(n=>items.some(i=>normalize(i.name)===normalize(n) && fresh(i) && remaining(i)<=3));
const urgentCount = (r:Recipe,items:Item[]) => expiringIngredients(r,items).length;
const guide = (name:string,storage:Storage) => normalize(name)==='달걀' ? '냉장 보관하고 제품에 표시된 소비기한을 확인하세요.' : ['두부','우유'].includes(name) ? '제품 표시의 보관 조건을 따르고 개봉 후에는 상태를 확인하세요.' : storage==='냉동' ? '밀폐해 냉동하고 해동한 식재료의 재냉동은 피하세요.' : '밀폐 용기에 담고 식품별 표시 보관 조건과 소비기한을 확인하세요.';
function Button({title,onPress,secondary=false,danger=false,disabled=false}:{title:string;onPress:()=>void;secondary?:boolean;danger?:boolean;disabled?:boolean}){
  return <Pressable accessibilityRole="button" disabled={disabled} onPress={onPress} style={({pressed})=>[s.button,secondary&&s.secondary,danger&&s.danger,disabled&&{opacity:.45},pressed&&{opacity:.75}]}><Text style={[s.buttonText,secondary&&{color:C.dark},danger&&{color:C.red}]}>{title}</Text></Pressable>;
}
function Field({label,value,onChange,placeholder,secure=false,numeric=false}:{label:string;value:string;onChange:(s:string)=>void;placeholder?:string;secure?:boolean;numeric?:boolean}){
  return <View style={s.field}><Text style={s.label}>{label}</Text><TextInput accessibilityLabel={label} value={value} onChangeText={onChange} placeholder={placeholder} placeholderTextColor="#8A9AB0" secureTextEntry={secure} keyboardType={numeric?'decimal-pad':'default'} autoCapitalize="none" autoCorrect={false} style={s.input}/></View>;
}
function Chip({title,selected,onPress}:{title:string;selected:boolean;onPress:()=>void}){
  return <Pressable accessibilityRole="button" accessibilityState={{selected}} onPress={onPress} style={[s.chip,selected&&s.chipOn]}><Text style={[s.note,selected&&{color:C.blue,fontWeight:'700'}]}>{title}</Text></Pressable>;
}

function ScanIngredientPicker({row, onChange}: {row: ScanRow; onChange: (patch: Partial<ScanRow>) => void}) {
  const [query, setQuery] = useState('');
  const [result, setResult] = useState<{query:string; items:IngredientMaster[]; error?:string} | null>(null);
  useEffect(() => {
    if (!live || !query.trim()) return;
    let active = true;
    const timer = setTimeout(async () => {
      try {
        const items = await fridgeApi.searchIngredients(query);
        if (active) setResult({query, items});
      } catch {
        if (active) setResult({query, items:[], error:'기준 재료를 불러오지 못했습니다. 직접 입력할 수 있습니다.'});
      }
    }, 250);
    return () => { active = false; clearTimeout(timer); };
  }, [query]);

  function editName(name: string) {
    setQuery(name);
    onChange({
      name, suggestion:undefined, matched:undefined, days:undefined,
      ...(!row.expiryEdited && live ? {expiry:''} : {}),
    });
  }
  function choose(item: IngredientMaster) {
    setQuery('');
    const unit = item.defaultUnit ?? '';
    const days = storageDaysOf(item);
    onChange({
      name:item.name, matched:true, suggestion:undefined, unit, days,
      quantity:unit && unit === row.unit.trim() ? row.quantity : '',
      ...(!row.expiryEdited ? {expiry:expiryFor(days,row.storage)} : {}),
    });
  }
  return <>
    <Field label="재료명" value={row.name} onChange={editName}/>
    {!!row.suggestion && row.suggestion !== row.name &&
      <Pressable onPress={() => setQuery(row.suggestion!)}><Text style={s.link}>혹시 “{row.suggestion}”인가요? 기준 재료 보기</Text></Pressable>}
    {!!query.trim() && result?.query === query && <>
      {result.items.map(item => <Pressable key={item.id} accessibilityRole="button" onPress={() => choose(item)} style={s.chip}>
        <Text style={s.link}>{item.name} 선택</Text>
      </Pressable>)}
      {!result.items.length && <Text style={s.tiny}>{result.error || '검색 결과가 없습니다. 직접 입력한 이름으로 등록할 수 있습니다.'}</Text>}
    </>}
  </>;
}
function Heading({title,action,onPress}:{title:string;action?:string;onPress?:()=>void}){
  return <View style={s.row}><Text style={s.section}>{title}</Text>{action&&onPress?<Pressable onPress={onPress}><Text style={s.link}>{action} ›</Text></Pressable>:null}</View>;
}
function ItemCard({item,onPress}:{item:Item;onPress:()=>void}){
  return <Pressable onPress={onPress} style={s.itemCard}><Text style={s.food}>{icon(item)}</Text><Text style={s.section}>{item.name}</Text><Text style={s.note}>{item.quantity}{item.unit} · {item.storage}</Text><Text style={[s.expiry,remaining(item)<=3&&{color:C.red}]}>{expiryText(item)}</Text></Pressable>;
}
export default function App(){
  const kakaoSdkInitialized=useRef(false);
  const nextDemoItemId=useRef(1);
  const [accounts,setAccounts]=useState<Account[]>([DEMO]);
  const [session,setSession]=useState<Account|null>(null);
  const [inventories,setInventories]=useState<Record<string,Item[]>>(()=>({demo:seed()}));
  const [auth,setAuth]=useState<'login'|'signup'>('login');
  const [authVisible,setAuthVisible]=useState(true);
  const [busy,setBusy]=useState(false);
  const [kakaoBusy,setKakaoBusy]=useState(false);
  const [remoteRecipes,setRemoteRecipes]=useState<Recipe[]>([]);
  const [scanRows,setScanRows]=useState<ScanRow[]>([]);
  const [photo,setPhoto]=useState<ImagePicker.ImagePickerAsset|null>(null);
  const [scanSource,setScanSource]=useState('');
  const [scanKind,setScanKind]=useState<RecognizeKind>('groceries');
  const [scanError,setScanError]=useState('');
  const [pendingTab,setPendingTab]=useState<Tab>('home');
  const [id,setId]=useState(''); const [password,setPassword]=useState(''); const [name,setName]=useState(''); const [confirm,setConfirm]=useState('');
  const [showPassword,setShowPassword]=useState(false); const [error,setError]=useState('');
  const [tab,setTab]=useState<Tab>('home'); const [query,setQuery]=useState('');
  const [filter,setFilter]=useState<'전체'|'임박'|Storage>('전체');
  const [draft,setDraft]=useState<ItemDraft|null>(null); const [recipe,setRecipe]=useState<Recipe|null>(null);
  const [possibleOnly,setPossibleOnly]=useState(false); const [notice,setNotice]=useState(true);
  const [withdrawCheck,setWithdrawCheck]=useState(false);
  const [message,setMessage]=useState('');
  const items=useMemo(()=>session?(inventories[session.id]||[]):[],[session,inventories]);
  const sorted=useMemo(()=>[...items].sort((a,b)=>remaining(a)-remaining(b)),[items]);
  const urgent=sorted.filter(i=>remaining(i)>=0 && remaining(i)<=3), expired=sorted.filter(i=>remaining(i)<0);
  const ranked=live && session ? remoteRecipes : !session ? RECIPES : [...RECIPES].sort((a,b)=>match(b,items)-match(a,items)||urgentCount(b,items)-urgentCount(a,items)||a.mins-b.mins);
  const possible=session?ranked.filter(r=>missing(r,items).length===0):ranked;
  const featuredExpiring = session && ranked[0] ? expiringIngredients(ranked[0], items) : [];
  const updateItems=(next:Item[])=>{if(session)setInventories(prev=>({...prev,[session.id]:next}));};
  const go=(next:Tab)=>{if(busy)return;setDeleteCheck(false);setWithdrawCheck(false);setResetCheck(false);setTab(next);setDraft(null);setRecipe(null);setMessage('');};
  const refreshRemote=async (account:Account)=>{
    if(!account.token) throw new Error('로그인 세션을 확인하세요.');
    const [list, recommendations]=await Promise.all([
      fridgeApi.list(account.token),fridgeApi.recommendations(account.token),
    ]);
    if(!Array.isArray(list)||!Array.isArray(recommendations))throw new Error('목록/추천 API 응답 형식을 확인하세요.');
    setInventories(prev=>({...prev,[account.id]:list}));
    setRemoteRecipes(recommendations.map(r=>({
      id:r.id,name:r.name,emoji:'',mins:r.minutes,ingredients:r.ingredients,steps:r.steps,server:r,
    })));
  };
  const enter=(account:Account)=>{
    setSession(account);setAuthVisible(false);setTab(pendingTab);
    setPendingTab('home');setError('');setPassword('');setConfirm('');setQuery('');
    setFilter('전체');setPossibleOnly(false);setDraft(null);setRecipe(null);setMessage('');
  };
  const openAuth=(mode:'login'|'signup',next:Tab='home')=>{
    if(busy)return;
    setAuth(mode);setAuthVisible(true);setPendingTab(next);
    setError('');setPassword('');setConfirm('');
  };
  const submitAuth=async()=>{
    if(busy)return;
    const username=id.trim();
    if(!username||!password){setError('아이디와 비밀번호를 입력하세요.');return;}
    if(auth==='signup'){
      if(!name.trim()||!/^[A-Za-z0-9_]{3,20}$/.test(username)||password.length<4){
        setError('닉네임, 아이디, 비밀번호를 확인하세요.');return;
      }
      if(password!==confirm){setError('비밀번호가 일치하지 않습니다.');return;}
    }
    if(live){
      setBusy(true);setError('');
      try{
        const result=auth==='signup'?await fridgeApi.signup(username,password,name.trim()):await fridgeApi.login(username,password);
        await refreshRemote(result);enter(result);
      }catch(e){setError(e instanceof Error?e.message:'로그인 요청에 실패했습니다.');}
      finally{setBusy(false);}
      return;
    }
    if(auth==='signup'){
      if(accounts.some(a=>a.id===username)){setError('이미 사용 중인 아이디입니다.');return;}
      const account={id:username,password,name:name.trim()};
      setAccounts(prev=>[...prev,account]);setInventories(prev=>({...prev,[username]:[]}));enter(account);
    }else{
      const account=accounts.find(a=>a.id===username&&a.password===password);
      if(!account){setError('아이디 또는 비밀번호를 확인하세요.');return;}
      enter(account);
    }
  };
  const beginKakaoLogin=async()=>{
    if(busy)return;
    if(!live){setError('카카오 로그인은 서버 연결 모드에서 사용할 수 있습니다.');return;}
    if(!kakaoNativeAppKey){setError('카카오 네이티브 앱 키를 앱 설정에 추가해야 합니다.');return;}
    setError('');setBusy(true);setKakaoBusy(true);
    try{
      if(!kakaoSdkInitialized.current){
        const { initializeKakaoSDK } = await import('@react-native-kakao/core');
        await initializeKakaoSDK(kakaoNativeAppKey);
        kakaoSdkInitialized.current=true;
      }
      const { login: kakaoSdkLogin } = await import('@react-native-kakao/user');
      const kakaoSession=await kakaoSdkLogin();
      const account=await fridgeApi.kakaoNativeLogin(kakaoSession.accessToken);
      await refreshRemote(account);enter(account);
    }catch(e){setError(e instanceof Error?e.message:'카카오 로그인에 실패했습니다.');}
    finally{setBusy(false);setKakaoBusy(false);}
  };
  const openItem=(item?:Item)=>{if(!session){openAuth('login','fridge');return;}setDeleteCheck(false);setDraft(item?{...item,quantity:String(item.quantity)}:{id:'',name:'',quantity:'1',unit:'개',bought:date(),expiry:date(7),storage:'냉장'});setError('');setRecipe(null);setMessage('');};
  const saveItem=async()=>{
    if(!draft||!session||busy)return;
    const q=Number(draft.quantity);
    if(!draft.name.trim()||!Number.isFinite(q)||q<=0||!draft.unit.trim()||!validDate(draft.bought)||!validDate(draft.expiry)||draft.bought>draft.expiry){
      setError('재료명, 수량, 단위 및 날짜를 확인하세요.');return;
    }
    const body:IngredientInput={name:normalize(draft.name),quantity:q,unit:draft.unit.trim(),bought:draft.bought,expiry:draft.expiry,storage:draft.storage};
    setBusy(true);setError('');
    try{
      if(live){
        if(!session.token)throw new Error('로그인이 필요합니다.');
        if(draft.id) await fridgeApi.update(draft.id,body,session.token);
        else await fridgeApi.create(body,session.token);
      }else{
        const entry:Item={...body,id:draft.id||'item-'+nextDemoItemId.current++};
        updateItems(draft.id?items.map(i=>i.id===draft.id?entry:i):[...items,entry]);
      }
      if(draft.shoppingName){
        setShopping(prev=>({...prev,[session.id]:(prev[session.id]??[]).filter(name=>name!==draft.shoppingName)}));
      }
      setDraft(null);setTab('fridge');
      if(live){
        try{await refreshRemote(session);}catch{setMessage('저장은 완료됐지만 목록 갱신에 실패했습니다. 새로고침하세요.');return;}
      }
      setMessage(draft.shoppingName?'구매한 재료를 냉장고에 추가했습니다.':draft.id?'재료를 수정했습니다.':'재료를 등록했습니다.');
    }catch(e){setError(e instanceof Error?e.message:'저장에 실패했습니다.');}
    finally{setBusy(false);}
  };
  const removeItem=async()=>{
    if(!draft||!session||busy)return;
    setBusy(true);
    try{
      if(live){
        if(!session.token)throw new Error('로그인이 필요합니다.');
        await fridgeApi.remove(draft.id,session.token);
        try{await refreshRemote(session);}catch{setDraft(null);setTab('fridge');setMessage('삭제는 완료됐지만 목록 갱신에 실패했습니다.');return;}
      }else updateItems(items.filter(i=>i.id!==draft.id));
      setDraft(null);setMessage('재료를 삭제했습니다.');setTab('fridge');
    }catch(e){setError(e instanceof Error?e.message:'삭제에 실패했습니다.');}
    finally{setBusy(false);}
  };
  const capture=async(camera:boolean)=>{
    if(busy)return;
    setScanError('');setBusy(true);
    try{
      if(camera){
        const permission=await ImagePicker.requestCameraPermissionsAsync();
        if(!permission.granted){setScanError('카메라 권한을 허용해 주세요.');return;}
      }
      const result=camera
        ?await ImagePicker.launchCameraAsync({quality:0.6})
        :await ImagePicker.launchImageLibraryAsync({quality:0.6});
      if(result.canceled)return;
      setPhoto(result.assets[0]);setScanRows([]);setScanSource('');
    }catch{setScanError('사진을 불러올 수 없습니다. 다시 시도하세요.');}
    finally{setBusy(false);}
  };
  const recognizePhoto=async()=>{
    if(!photo||!session?.token||!live||busy)return;
    setBusy(true);setScanError('');
    try{
      const result=await fridgeApi.recognize(photo,scanKind,session.token);
      if(!Array.isArray(result))throw new Error('인식 API 응답 형식을 확인하세요.');
      setScanRows(result.map((r,i)=>({...r,id:r.id||'recognized-'+i,name:r.name||'',quantity:String(r.quantity??1),unit:r.unit||'개',bought:r.bought||date(),expiry:r.expiry||'',storage:LOCATIONS.includes(r.storage)?r.storage:'냉장',selected:true})));
      setScanSource('서버 인식 결과');
      if(!result.length)setScanError('인식된 재료가 없습니다. 다시 촬영해 주세요.');
    }catch(e){setScanError(e instanceof Error?e.message:'인식에 실패했습니다.');}
    finally{setBusy(false);}
  };
  const sampleScan=()=>{
    setScanSource('예시 인식 결과');setScanError('');
    setScanRows([
      {id:'scan-1',name:'달걀',quantity:'6',unit:'개',bought:date(),expiry:date(7),storage:'냉장',selected:true},
      {id:'scan-2',name:'토마토',quantity:'3',unit:'개',bought:date(),expiry:date(3),storage:'냉장',selected:true},
      {id:'scan-3',name:'두부',quantity:'1',unit:'모',bought:date(),expiry:date(2),storage:'냉장',selected:true},
    ]);
  };
  const patchScan=(id:string,patch:Partial<ScanRow>)=>setScanRows(prev=>prev.map(r=>r.id===id?{...r,...patch}:r));
  const registerScan=async()=>{
    if(!session){openAuth('login','scan');return;}
    if(busy)return;
    const selected=scanRows.filter(r=>r.selected);
    if(!selected.length){setScanError('등록할 재료를 선택하세요.');return;}
    if(selected.some(r=>!r.name.trim()||!r.unit.trim()||!Number.isFinite(Number(r.quantity))||Number(r.quantity)<=0||!validDate(r.bought)||!validDate(r.expiry)||r.bought>r.expiry)){
      setScanError('선택한 재료의 이름, 수량과 날짜를 확인하세요.');return;
    }
    const payload:IngredientInput[]=selected.map(r=>({name:normalize(r.name),quantity:Number(r.quantity),unit:r.unit,bought:r.bought,expiry:r.expiry,storage:r.storage}));
    setBusy(true);setScanError('');
    try{
      if(live){
        if(!session.token)throw new Error('로그인이 필요합니다.');
        if(scanSource!=='서버 인식 결과')throw new Error('예시 인식 결과는 실제 DB에 등록할 수 없습니다.');
        const failed=await fridgeApi.registerBatch(payload,session.token);
        if(failed.length){
          // 등록된 항목은 목록에서 빼고, 실패한 항목만 남겨 다시 시도할 수 있게 한다.
          setScanRows(selected.filter((_,i)=>failed.includes(i)));
          setScanError(payload.length+'개 중 '+failed.length+'개 등록에 실패했습니다. 남은 항목을 확인하고 다시 등록하세요.');
          try{await refreshRemote(session);}catch{/* 목록 갱신 실패는 다음 새로고침에서 복구된다 */}
          return;
        }
        setScanRows([]);setPhoto(null);setScanSource('');
        try{await refreshRemote(session);}catch{setTab('fridge');setMessage('등록 완료. 목록 갱신에 실패했습니다. 새로고침하세요.');return;}
      }else updateItems([...items,...payload.map((r,i)=>({...r,id:'scan-'+Date.now()+'-'+i}))]);
      setScanRows([]);setPhoto(null);setScanSource('');setTab('fridge');setMessage(payload.length+'개 재료를 등록했습니다.');
    }catch(e){setScanError(e instanceof Error?e.message:'등록 요청에 실패했습니다.');}
    finally{setBusy(false);}
  };
  const [deleteCheck,setDeleteCheck]=useState(false);
  const [resetCheck,setResetCheck]=useState(false);
  const [shopping,setShopping]=useState<Record<string,string[]>>({});
  const shoppingItems=session?(shopping[session.id]||[]):[];
  const openPurchase=async(name:string)=>{
    if(!session||busy)return;
    setBusy(true);setError('');setMessage('');
    try{
      const matches=live?await fridgeApi.searchIngredients(name):[];
      const master=matches.find(item=>normalize(item.name)===normalize(name));
      const days=master?storageDaysOf(master):undefined;
      setDraft({id:'',name,shoppingName:name,quantity:'1',unit:master?.defaultUnit??'',
        bought:date(),expiry:days?expiryFor(days,'냉장'):'',storage:'냉장',days});
    }catch(e){setMessage(e instanceof Error?e.message:'재료 정보를 불러오지 못했습니다.');}
    finally{setBusy(false);}
  };
  const addShopping=(names:string[])=>{if(!session)return;setShopping(prev=>({...prev,[session.id]:[...new Set([...(prev[session.id]||[]),...names])]}));setMessage('부족한 재료를 장보기 목록에 추가했어요.');};
  const logout=async()=>{
    if(busy)return;
    if(live && session?.token){
      setBusy(true);
      try{await fridgeApi.logout(session.token);}
      catch(e){setMessage(e instanceof Error?e.message:'로그아웃에 실패했습니다.');return;}
      finally{setBusy(false);}
    }
    setSession(null);setAuthVisible(true);setPendingTab('home');setConfirm('');setTab('home');setAuth('login');setScanRows([]);setMessage('');setWithdrawCheck(false);setPhoto(null);setScanSource('');setRemoteRecipes([]);setPassword('');setError('');setId('');setName('');setDraft(null);setRecipe(null);setResetCheck(false);setDeleteCheck(false);};
  const withdraw=async()=>{
    if(busy||!session)return;
    const gone=session;
    setBusy(true);setMessage('');
    try{
      if(live){
        if(!gone.token)throw new Error('로그인이 필요합니다.');
        await fridgeApi.deleteAccount(gone.token);
        // 카카오 연결도 끊어야 다시 가입할 때 동의 화면부터 시작한다. 실패해도 서버 계정은 이미 삭제됐다.
        if(gone.id.startsWith('kakao:')){
          try{
            if(!kakaoSdkInitialized.current){
              const { initializeKakaoSDK } = await import('@react-native-kakao/core');
              await initializeKakaoSDK(kakaoNativeAppKey);
              kakaoSdkInitialized.current=true;
            }
            const { unlink } = await import('@react-native-kakao/user');
            await unlink();
          }catch{}
        }
      }else{
        setAccounts(prev=>prev.filter(a=>a.id!==gone.id));
        setInventories(prev=>{const next={...prev};delete next[gone.id];return next;});
      }
      setShopping(prev=>{const next={...prev};delete next[gone.id];return next;});
      setSession(null);setAuthVisible(true);setPendingTab('home');setTab('home');setAuth('login');
      setPassword('');setConfirm('');setId('');setName('');setError('');setScanRows([]);setPhoto(null);setScanSource('');setRemoteRecipes([]);
      setDraft(null);setRecipe(null);setResetCheck(false);setDeleteCheck(false);setWithdrawCheck(false);
      setMessage('회원 탈퇴가 완료되었습니다. 계정과 냉장고 정보가 모두 삭제되었습니다.');
    }catch(e){setMessage(e instanceof Error?e.message:'회원 탈퇴에 실패했습니다.');}
    finally{setBusy(false);}
  };
  const shown=sorted.filter(i=>(!query.trim()||normalize(i.name).includes(normalize(query)))&&(filter==='전체'||(filter==='임박'?remaining(i)>=0&&remaining(i)<=3:i.storage===filter)));
  const stats=<View style={s.stats}>{[[items.length,'전체 재료'],[urgent.length,'임박 재료'],[expired.length,'기한 경과']].map(([v,l])=><View key={l} style={s.stat}><Text style={s.statNum}>{v}</Text><Text style={s.note}>{l}</Text></View>)}</View>;
  return <SafeAreaProvider><SafeAreaView style={s.safe} edges={['top','bottom']}><StatusBar barStyle="dark-content"/><KeyboardAvoidingView style={s.frame} behavior={Platform.OS==='ios'?'padding':undefined}>
    <View style={s.top}>
      <Pressable onPress={()=>{if(session){setAuthVisible(false);go('home');}else openAuth('login','home');}}><Text style={s.topBrand}>냉장고를 부탁해</Text></Pressable>
      <View style={s.headerActions}>
        {session?<Pressable onPress={()=>go('my')}><Text style={s.smallLink}>{session.name} ›</Text></Pressable>:<>
          <Pressable onPress={()=>openAuth('login',tab)}><Text style={s.smallLink}>로그인</Text></Pressable>
          <Pressable onPress={()=>openAuth('signup',tab)}><Text style={s.smallLink}>회원가입</Text></Pressable>
        </>}
      </View>
    </View>
    {(authVisible||!session) ? <ScrollView contentContainerStyle={s.authContent} keyboardShouldPersistTaps="handled">
      {auth==='signup'&&<Pressable onPress={()=>openAuth('login','home')}><Text style={s.link}>‹ 로그인으로 돌아가기</Text></Pressable>}
      <Text style={s.title}>{auth==='login'?'로그인':'회원가입'}</Text>
      {!!message&&<Text accessibilityRole="alert" style={s.success}>{message}</Text>}
      <View style={s.authCard}>
      {auth==='signup'&&<Field label="닉네임" value={name} onChange={setName} placeholder="닉네임"/>}
      <Field label="아이디" value={id} onChange={setId} placeholder="아이디"/>
      <Field label="비밀번호" value={password} onChange={setPassword} placeholder="비밀번호" secure={!showPassword}/>
      {auth==='signup'&&<Field label="비밀번호 확인" value={confirm} onChange={setConfirm} secure={!showPassword}/>}
      <Pressable onPress={()=>setShowPassword(v=>!v)}><Text style={s.link}>{showPassword?'비밀번호 숨기기':'비밀번호 표시'}</Text></Pressable>
      {!!error&&<Text accessibilityRole="alert" style={s.error}>{error}</Text>}
      <Button title={busy?'처리 중...':auth==='login'?'로그인':'회원가입 완료'} onPress={submitAuth} disabled={busy}/>
      <Pressable accessibilityRole="button" disabled={busy||!kakaoNativeAppKey} style={[s.kakao,(!kakaoNativeAppKey||busy)&&{opacity:.55}]} onPress={beginKakaoLogin}><Text style={s.kakaoText}>{kakaoBusy?'카카오 연결 중...':`●  카카오로 ${auth==='login'?'로그인':'시작하기'}`}</Text></Pressable>
      {!kakaoNativeAppKey&&<Text style={s.tiny}>카카오 네이티브 앱 키를 설정하고 개발용 앱을 빌드해야 카카오톡 로그인에 연결됩니다.</Text>}
      <Button secondary title={auth==='login'?'회원가입':'로그인으로 돌아가기'} onPress={()=>openAuth(auth==='login'?'signup':'login',pendingTab)}/>
      </View>
      {!live&&<View style={s.demo}><Text style={s.label}>테스트 계정</Text><Text style={s.note}>demo / 1234</Text><Button secondary title="테스트 계정 입력" onPress={()=>{setAuth('login');setId(DEMO.id);setPassword('1234');setError('');}}/><Text style={s.tiny}>실제 비밀번호는 입력하지 마세요.</Text></View>}
    </ScrollView> : <>
      <ScrollView key={draft?'draft':tab} contentContainerStyle={s.content} keyboardShouldPersistTaps="handled">
      {!!message&&<Text accessibilityRole="alert" style={s.success}>{message}</Text>}
      {draft ? <>
        <Pressable onPress={()=>{setDraft(null);setDeleteCheck(false);setError('');}}><Text style={s.link}>‹ 돌아가기</Text></Pressable><Text style={s.title}>{draft.id?'재료 수정':'재료 등록'}</Text>
        <View style={s.panel}>
          <Field label="재료 이름" value={draft.name} onChange={v=>setDraft({...draft,name:v})} placeholder="예: 토마토"/>
          <Field label="수량" value={draft.quantity} onChange={v=>setDraft({...draft,quantity:v})} numeric/>
          <Field label="단위" value={draft.unit} onChange={v=>setDraft({...draft,unit:v})} placeholder="개, g, 팩"/>
          <Field label="구매일 (YYYY-MM-DD)" value={draft.bought} onChange={v=>setDraft({...draft,bought:v})}/>
          <Field label="소비기한 (YYYY-MM-DD)" value={draft.expiry} onChange={v=>setDraft({...draft,expiry:v,expiryEdited:true})}/>
          <Text style={s.label}>보관 위치</Text><View style={s.chips}>{LOCATIONS.map(l=><Chip key={l} title={l} selected={draft.storage===l} onPress={()=>setDraft({...draft,storage:l,...(draft.days&&!draft.expiryEdited?{expiry:expiryFor(draft.days,l)}:{})})}/>)}</View>
          {!!draft.days&&!draft.expiryEdited&&!draft.expiry&&<Text style={s.tiny}>{draft.storage} 보관은 기본 소비기한이 없어요. 날짜를 직접 입력하세요.</Text>}
          <Text style={s.note}>보관 가이드 · {guide(draft.name,draft.storage)}</Text>
          {!!error&&<Text style={s.error}>{error}</Text>}<Button title={busy?'저장 중...':'저장하기'} disabled={busy} onPress={()=>{setDeleteCheck(false);saveItem();}}/>
          {draft.id&&<><Button title={deleteCheck?'삭제 확정':'재료 삭제'} danger onPress={()=>{if(deleteCheck){removeItem();setDeleteCheck(false);}else setDeleteCheck(true);}}/>{deleteCheck&&<Button title="삭제 취소" secondary onPress={()=>setDeleteCheck(false)}/>}</>}
        </View>
      </> : tab==='home' ? <>
        <View style={s.intro}>
          <Text style={s.kicker}>오늘의 식탁</Text>
          <Text style={s.heroTitle}>오늘의 음식을{'\n'}추천해 드립니다.</Text>
          <Text style={s.note}>냉장고 속 재료로 만들 수 있는 메뉴를 찾아보세요.</Text>
        </View>
        {ranked[0]&&<Pressable style={s.feature} onPress={()=>{setTab('recipes');setRecipe(ranked[0]);}}>
          <View style={s.featureTop}><Text style={s.kicker}>오늘의 추천</Text><Text style={s.featureNo}>추천 메뉴</Text></View>
          <View style={s.plate}>{!ranked[0].server&&recipeArt[ranked[0].id]?<Image source={recipeArt[ranked[0].id]} style={s.foodArt} resizeMode="contain"/>:<Text style={s.plateFood}>🍽</Text>}</View>
          <Text style={s.featureName}>{ranked[0].name}</Text>
          <Text style={s.featureMeta}>{ranked[0].mins}분 {session?' · '+match(ranked[0],items)+'% 재료 일치':' · 오늘의 추천 메뉴'}</Text>
          {featuredExpiring.length > 0 && <Text style={s.featureMeta}>
            소비기한 3일 이내 {featuredExpiring.length}종 활용 · {featuredExpiring.slice(0,3).join(', ')}{featuredExpiring.length > 3 ? ' 외 '+(featuredExpiring.length-3)+'종' : ''}
          </Text>}
          <Text style={s.featureLink}>레시피 보기  →</Text>
        </Pressable>}
        <View style={s.quickActions}>
          <Pressable style={[s.quick,s.quickBlue]} onPress={()=>go('scan')}><Text style={s.quickIcon}>◎</Text><Text style={s.section}>재료 촬영</Text><Text style={s.note}>사진으로 재료 등록</Text></Pressable>
          <Pressable style={s.quick} onPress={()=>session?go('fridge'):openAuth('login','fridge')}><Text style={s.quickIcon}>▣</Text><Text style={s.section}>내 냉장고</Text><Text style={s.note}>보유 재료 확인</Text></Pressable>
        </View>
        {session&&<><Heading title="소비기한 임박" action="전체 보기" onPress={()=>go('fridge')}/><View style={s.panel}>{urgent.length?urgent.map(i=><Pressable key={i.id} style={s.row} onPress={()=>openItem(i)}><Text style={s.label}>{i.name}</Text><Text style={s.error}>{expiryText(i)}</Text></Pressable>):<Text style={s.note}>임박한 재료가 없습니다.</Text>}</View></>}
        {!session&&<Text style={s.tiny}>로그인하면 등록한 재료를 기준으로 메뉴를 추천합니다.</Text>}
      </> : tab==='scan' ? <>
        <Text style={s.title}>재료 촬영</Text><Text style={s.note}>사진을 촬영한 다음 결과를 확인하고 등록하세요.</Text>
        <View style={s.scanBox}>
          {photo?<Image source={{uri:photo.uri}} style={s.scanImage} resizeMode="contain"/>:<View style={s.scanFrame}><Text style={s.scanIcon}>◎</Text><Text style={s.note}>식재료가 화면 안에 들어오도록 촬영</Text></View>}
        </View>
        <View style={s.quickActions}><View style={{flex:1}}><Button title="카메라 촬영" onPress={()=>capture(true)} disabled={busy}/></View><View style={{flex:1}}><Button secondary title="앨범에서 선택" onPress={()=>capture(false)} disabled={busy}/></View></View>
        {live?<>
          <View style={s.chips}><Chip title="장본 물건 사진" selected={scanKind==='groceries'} onPress={()=>setScanKind('groceries')}/><Chip title="영수증" selected={scanKind==='receipt'} onPress={()=>setScanKind('receipt')}/></View>
          <Text style={s.tiny}>선택한 사진은 재료 인식을 위해 AI 서버로 전송됩니다. 영수증의 카드·결제 정보가 보이지 않게 촬영하세요. 인식에는 최대 몇십 초가 걸릴 수 있습니다.</Text>
          <Button title={busy?'인식 중... (잠시만 기다려 주세요)':'인식 요청'} disabled={!photo||busy} onPress={()=>session?recognizePhoto():openAuth('login','scan')}/>
        </>:<><Text style={s.tiny}>사진 인식 서버 미연동 · 아래 예시 결과로 등록 과정을 확인할 수 있습니다.</Text><Button secondary title="예시 인식 결과 불러오기" onPress={sampleScan} disabled={busy}/></>}
        <View style={s.row}><Text style={s.section}>인식 결과</Text><Text style={s.note}>{scanRows.filter(r=>r.selected).length}개 선택</Text></View>
        {!!scanSource&&<Text style={s.note}>{scanSource} · 저장 전 정보를 확인하세요.</Text>}
        {!scanRows.length&&<View style={s.panel}><Text style={s.note}>아직 인식 결과가 없습니다.</Text></View>}
        {scanRows.map((r,i)=><View key={r.id} style={s.panel}>
          <View style={s.row}><Text style={s.section}>{String(i+1).padStart(2,'0')}  식재료</Text><Switch value={r.selected} onValueChange={v=>patchScan(r.id,{selected:v})}/></View>
          {!!r.rawText&&<Text style={s.note}>원문 · {r.rawText}</Text>}
          <ScanIngredientPicker row={r} onChange={patch=>patchScan(r.id,patch)}/>
          {r.matched===false&&<Text style={s.tiny}>목록에 없는 재료입니다. 이름을 확인하고 소비기한을 직접 입력하세요.</Text>}
          <View style={s.quickActions}><View style={{flex:1}}><Field label="수량" value={r.quantity} onChange={v=>patchScan(r.id,{quantity:v})} numeric/></View><View style={{flex:1}}><Field label="단위" value={r.unit} onChange={v=>patchScan(r.id,{unit:v})} placeholder="개, g, 팩, 봉지"/></View></View>
          {r.matched && !r.unit && <Text style={s.tiny}>사용할 단위를 입력하세요.</Text>}
          {r.quantity==='' && <Text style={s.tiny}>수량을 입력하세요.</Text>}
          <Field label="구매일" value={r.bought} onChange={v=>patchScan(r.id,{bought:v})} placeholder="YYYY-MM-DD"/>
          <Field label="소비기한" value={r.expiry} onChange={v=>patchScan(r.id,{expiry:v,expiryEdited:true})} placeholder="YYYY-MM-DD"/>
          <View style={s.chips}>{LOCATIONS.map(l=><Chip key={l} title={l} selected={r.storage===l} onPress={()=>patchScan(r.id,{storage:l,...(r.days&&!r.expiryEdited?{expiry:expiryFor(r.days,l)}:{})})}/>)}</View>
          {!!r.days&&!r.expiryEdited&&!r.expiry&&<Text style={s.tiny}>{r.storage} 보관은 기본 소비기한이 없어요. 날짜를 직접 입력하세요.</Text>}
        </View>)}
        {!!scanError&&<Text style={s.error}>{scanError}</Text>}
        <Button title={busy?'등록 중...':'선택한 재료 등록'} onPress={registerScan} disabled={!scanRows.some(r=>r.selected)||busy}/>
      </> : !session&&tab!=='recipes' ? <View style={s.panel}><Text style={s.title}>로그인이 필요합니다.</Text><Button title="로그인" onPress={()=>openAuth('login',tab)}/></View> : tab==='fridge' ? <>
        <Text style={s.title}>내 냉장고</Text><Text style={s.note}>등록한 재료를 확인하고 관리할 수 있습니다.</Text>{stats}
        <Button title="+ 재료 등록하기" onPress={()=>openItem()}/><Button secondary title="사진으로 등록" onPress={()=>go('scan')}/>{live&&session&&<Button secondary title="목록 새로고침" onPress={async()=>{try{await refreshRemote(session);setMessage('목록을 갱신했습니다.');}catch{setMessage('목록 갱신 실패');}}}/>}
        <TextInput accessibilityLabel="재료 검색" value={query} onChangeText={setQuery} placeholder="재료 이름 검색" style={s.input}/>
        <View style={s.chips}>{(['전체','임박',...LOCATIONS] as const).map(l=><Chip key={l} title={l} selected={filter===l} onPress={()=>setFilter(l)}/>)}</View>
        <Text style={s.note}>검색 결과 {shown.length}개 · 소비기한 가까운 순</Text>
        <View style={s.grid}>{shown.map(i=><ItemCard key={i.id} item={i} onPress={()=>openItem(i)}/>)}</View>{!shown.length&&<View style={s.panel}><Text style={s.note}>해당하는 재료가 없어요.</Text></View>}
      </> : tab==='recipes' ? <>
        <Text style={s.title}>메뉴 추천</Text><Text style={s.note}>보유 재료와 소비기한을 기준으로 메뉴를 추천합니다.</Text>
        {session&&<View style={s.row}><Text style={s.label}>바로 조리 가능한 메뉴만</Text><Switch value={possibleOnly} onValueChange={v=>{setPossibleOnly(v);setRecipe(null);}}/></View>}
        {(possibleOnly?possible:ranked).map(r=>{
          const expanded=recipe?.id===r.id;
          return <View key={r.id} style={s.recipeGroup}>
            <Pressable accessibilityRole="button" accessibilityState={{expanded}} onPress={()=>{setRecipe(expanded?null:r);setMessage('');}} style={s.recipeRow}>
              <View style={s.recipeThumb}>{!r.server&&recipeArt[r.id]?<Image source={recipeArt[r.id]} style={s.thumbArt}/>:<Text style={s.food}>🍽</Text>}</View>
              <View style={{flex:1,gap:5}}><Text style={s.section}>{r.name}</Text><Text style={s.link}>{r.mins}분{session?' · '+match(r,items)+'% 일치':''}</Text><Text style={s.note}>{session?(missing(r,items).length?'부족: '+missing(r,items).join(', '):'보유 재료로 조리 가능'):'추천 메뉴'}</Text></View>
              <Text style={s.smallLink}>{expanded?'접기 −':'상세 +'}</Text>
            </Pressable>
            {expanded&&<View style={s.recipeDetail}>
              <Text style={s.label}>필요한 재료</Text>
              {r.ingredients.map(n=><Text key={n} style={s.note}>{session?(missing(r,items).includes(n)?'부족 · ':'보유 · '):''}{n}</Text>)}
              {session&&<><Text style={s.label}>추천 이유</Text><Text style={s.note}>{r.server?.reason||('임박 재료 '+urgentCount(r,items)+'개 · 추가 구매 '+missing(r,items).length+'개')}</Text></>}
              <Text style={s.label}>조리 방법</Text>{r.steps.map((step,i)=><Text key={i} style={s.note}>{i+1}. {step}</Text>)}
              {session&&missing(r,items).length>0&&<Button secondary title="부족 재료 장보기 목록에 추가" onPress={()=>addShopping(missing(r,items))}/>}
              <Pressable onPress={()=>setRecipe(null)}><Text style={s.link}>상세 레시피 접기 −</Text></Pressable>
            </View>}
          </View>;
        })}
        {(!ranked.length||possibleOnly&&!possible.length)&&<Text style={s.note}>지금 바로 조리할 수 있는 메뉴가 없어요.</Text>}
      </> : <>
        <Text style={s.title}>마이페이지</Text><View style={s.panel}><Text style={s.bigFood}>☺</Text><Text style={s.section}>{session?.name}님</Text><Text style={s.note}>@{session?.id}</Text>{stats}</View>
        <View style={s.panel}><Heading title="장보기 목록"/>
          {shoppingItems.length ? shoppingItems.map(n=><View key={n} style={s.row}>
            <Text style={s.label}>{n}</Text>
            <Pressable accessibilityRole="button" accessibilityLabel={n+' 구매 완료 후 냉장고에 등록'}
              disabled={busy} onPress={()=>openPurchase(n)}>
              <Text style={s.link}>구매 완료 · 냉장고에 등록</Text>
            </Pressable>
          </View>) : <Text style={s.note}>추천 메뉴에서 부족한 재료를 추가해 보세요.</Text>}
        </View>
        <View style={s.panel}><View style={s.row}><View style={{flex:1}}><Text style={s.label}>소비기한 알림 설정 (시연)</Text><Text style={s.tiny}>실제 푸시 알림은 서버 연동 후 지원</Text></View><Switch value={notice} onValueChange={setNotice}/></View>
        {!live&&<Button title={resetCheck?'예시 데이터로 초기화 확정':'예시 데이터로 초기화'} secondary onPress={()=>{if(resetCheck){updateItems(seed());setResetCheck(false);setMessage('예시 데이터로 초기화했어요.');}else setResetCheck(true);}}/>}{resetCheck&&<Button title="초기화 취소" secondary onPress={()=>setResetCheck(false)}/>}
        <Button danger title="로그아웃" onPress={logout} disabled={busy}/></View>
        {session&&session.id!==DEMO.id&&<View style={s.panel}>
          <Text style={s.label}>회원 탈퇴</Text>
          <Text style={s.tiny}>계정, 냉장고 재료, 장보기 목록이 모두 삭제되며 되돌릴 수 없습니다.{session.id.startsWith('kakao:')?' 카카오 계정 연결도 해제됩니다.':''}</Text>
          {withdrawCheck&&<Text style={s.error}>정말 탈퇴하시겠어요? 한 번 더 누르면 바로 삭제됩니다.</Text>}
          <Button danger title={busy&&withdrawCheck?'탈퇴 처리 중...':withdrawCheck?'확인: 회원 탈퇴':'회원 탈퇴'} onPress={()=>withdrawCheck?void withdraw():setWithdrawCheck(true)} disabled={busy}/>
          {withdrawCheck&&<Button secondary title="취소" onPress={()=>setWithdrawCheck(false)} disabled={busy}/>}
        </View>}<Text style={s.tiny}>{live?'서버 연결 모드 · 내 계정의 냉장고':'시연 모드 · 실제 인증 및 DB 미연동'}</Text>
      </>}
      </ScrollView>
      {!draft&&<View style={s.nav}>{TABS.map(t=><Pressable accessibilityRole="tab" accessibilityState={{selected:tab===t.id}} key={t.id} style={s.navItem} onPress={()=>{if(busy)return;if((t.id==='fridge'||t.id==='my')&&!session)openAuth('login',t.id);else go(t.id);}}><Text style={[s.navIcon,tab===t.id&&{color:C.blue}]}>{t.icon}</Text><Text style={[s.tiny,tab===t.id&&{color:C.blue,fontWeight:'800'}]}>{t.title}</Text></Pressable>)}</View>}
    </>}
  </KeyboardAvoidingView></SafeAreaView></SafeAreaProvider>;
}
const s=StyleSheet.create({
 safe:{flex:1,backgroundColor:C.bg},frame:{flex:1,width:'100%',maxWidth:600,alignSelf:'center'},
 authContent:{padding:24,paddingTop:36,paddingBottom:36,gap:14},logo:{width:54,height:54,borderRadius:12,backgroundColor:C.blue,alignItems:'center',justifyContent:'center'},logoIcon:{color:'white',fontSize:30,fontWeight:'800'},brand:{fontSize:27,fontWeight:'800',color:C.ink,letterSpacing:-1},authCard:{backgroundColor:C.surface,borderRadius:14,padding:20,gap:12,borderWidth:1,borderColor:C.border},demo:{backgroundColor:C.pale,borderRadius:12,padding:16,gap:10},
 top:{flexDirection:'row',justifyContent:'space-between',alignItems:'center',paddingHorizontal:20,paddingVertical:15,borderBottomWidth:1,borderColor:C.border,backgroundColor:C.surface},topBrand:{fontWeight:'800',fontSize:17,color:C.dark},content:{padding:20,paddingBottom:34,gap:16},
 title:{fontSize:27,fontWeight:'800',color:C.ink,letterSpacing:-.7},heroTitle:{fontSize:27,lineHeight:36,fontWeight:'800',color:C.ink,letterSpacing:-1},hero:{backgroundColor:C.pale,padding:22,borderRadius:16,gap:15},heroHead:{fontWeight:'800',fontSize:23,color:C.dark},section:{fontSize:18,fontWeight:'800',color:C.ink},note:{color:C.muted,fontSize:14,lineHeight:21},tiny:{fontSize:11,color:C.muted,lineHeight:17},link:{fontSize:14,fontWeight:'700',color:C.blue},label:{fontSize:14,fontWeight:'700',color:C.ink},field:{gap:6},input:{borderWidth:1,borderColor:C.border,borderRadius:12,backgroundColor:C.surface,paddingHorizontal:14,paddingVertical:12,minHeight:46,fontSize:16,color:C.ink},
 button:{backgroundColor:C.blue,paddingVertical:14,paddingHorizontal:16,borderRadius:10,justifyContent:'center',alignItems:'center',minHeight:46},buttonText:{fontSize:15,fontWeight:'700',color:'white'},secondary:{backgroundColor:C.pale},danger:{backgroundColor:C.redBg},error:{color:C.red,fontSize:13,lineHeight:20},success:{color:C.green,backgroundColor:'#E4F5EC',padding:12,borderRadius:10,fontSize:13},
 headerActions:{flexDirection:'row',alignItems:'center',gap:14},smallLink:{fontSize:12,fontWeight:'600',color:C.dark},
  intro:{gap:9,paddingTop:8},kicker:{fontSize:11,letterSpacing:1.5,color:C.dark,fontWeight:'700'},
  feature:{backgroundColor:'#E7EFFC',borderWidth:1,borderColor:'#D5E1F4',padding:20,borderRadius:10,gap:9},
  featureTop:{flexDirection:'row',justifyContent:'space-between',alignItems:'center'},featureNo:{fontSize:14,color:C.muted},
  plate:{alignSelf:'center',width:187,height:187,alignItems:'center',justifyContent:'center'},foodArt:{width:187,height:187},thumbArt:{width:52,height:52},
  plateFood:{fontSize:76},featureName:{fontSize:23,fontWeight:'700',color:C.ink},featureMeta:{fontSize:13,color:C.muted},featureLink:{fontSize:14,fontWeight:'700',color:C.blue,marginTop:5},
  quickActions:{flexDirection:'row',gap:10},quick:{flex:1,borderWidth:1,borderColor:C.border,backgroundColor:'#fff',borderRadius:10,padding:14,gap:6},quickBlue:{backgroundColor:'#F0F5FD'},quickIcon:{fontSize:26,color:C.dark},
  kakao:{backgroundColor:'#FEE500',borderRadius:8,padding:14,alignItems:'center'},kakaoText:{color:'#191919',fontSize:14,fontWeight:'700'},
  scanBox:{height:210,borderWidth:1,borderColor:'#BACBE2',backgroundColor:'#E8EEF6',borderRadius:10,justifyContent:'center',padding:18},scanFrame:{flex:1,borderWidth:1,borderStyle:'dashed',borderColor:'#829BBC',alignItems:'center',justifyContent:'center',gap:12},scanIcon:{fontSize:50,color:C.dark},scanImage:{width:'100%',height:'100%'},
  recipeGroup:{backgroundColor:'#fff',borderWidth:1,borderColor:C.border,borderRadius:10,overflow:'hidden'},recipeThumb:{width:54,height:54,borderRadius:8,backgroundColor:C.pale,alignItems:'center',justifyContent:'center'},recipeDetail:{borderTopWidth:1,borderColor:C.border,padding:18,gap:12},
 row:{flexDirection:'row',alignItems:'center',justifyContent:'space-between',gap:10},panel:{backgroundColor:C.surface,padding:18,borderRadius:14,borderWidth:1,borderColor:C.border,gap:13},
 stats:{flexDirection:'row',borderRadius:12,backgroundColor:C.surface,paddingVertical:14,borderWidth:1,borderColor:C.border},stat:{flex:1,alignItems:'center',gap:4},statNum:{fontSize:23,fontWeight:'800',color:C.dark},
 chips:{flexDirection:'row',flexWrap:'wrap',gap:8},chip:{paddingHorizontal:13,paddingVertical:8,backgroundColor:C.surface,borderRadius:12,borderColor:C.border,borderWidth:1},chipOn:{backgroundColor:C.pale,borderColor:C.blue},
 grid:{flexDirection:'row',flexWrap:'wrap',justifyContent:'space-between',rowGap:12},itemCard:{width:'48%',padding:16,borderRadius:14,backgroundColor:C.surface,borderColor:C.border,borderWidth:1,gap:7,minHeight:139},food:{fontSize:35},expiry:{color:C.dark,fontSize:13,fontWeight:'700'},recipeHero:{backgroundColor:C.pale,borderRadius:14,padding:20,gap:9},bigFood:{fontSize:48},recipeRow:{flexDirection:'row',alignItems:'center',backgroundColor:C.surface,padding:14,gap:12},
 nav:{flexDirection:'row',backgroundColor:C.surface,borderTopWidth:1,borderColor:C.border,paddingVertical:7},navItem:{flex:1,alignItems:'center',gap:3,paddingVertical:5},navIcon:{fontSize:25,color:'#95A5BC'},
});
