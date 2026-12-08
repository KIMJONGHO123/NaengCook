import { File as ExpoFile } from 'expo-file-system';
import type { ImagePickerAsset } from 'expo-image-picker';

export type Storage = '냉장' | '냉동' | '실온';

export type IngredientInput = {
  name: string;
  quantity: number;
  unit: string;
  bought: string;
  expiry: string;
  storage: Storage;
};

export type Ingredient = IngredientInput & { id: string; category?: string | null };

type ServerStorage = 'REFRIGERATED' | 'FROZEN' | 'ROOM_TEMPERATURE';
const STORAGE_TO_SERVER: Record<Storage, ServerStorage> = { 냉장: 'REFRIGERATED', 냉동: 'FROZEN', 실온: 'ROOM_TEMPERATURE' };
const storageFromServer = (s: string | null | undefined): Storage =>
  s === 'FROZEN' ? '냉동' : s === 'ROOM_TEMPERATURE' ? '실온' : '냉장';

export type IngredientMaster = {
  id: number;
  name: string;
  defaultUnit: string | null;
  /** 냉장 기본 보관일. */
  defaultDays: number | null;
  frozenDays?: number | null;
  roomDays?: number | null;
};

/** 보관 방법별 기본 보관일. null이면 기본값이 없어 사용자가 날짜를 입력한다. */
export type StorageDays = Record<Storage, number | null>;

export const storageDaysOf = (m: { defaultDays: number | null; frozenDays?: number | null; roomDays?: number | null }): StorageDays =>
  ({ 냉장: m.defaultDays, 냉동: m.frozenDays ?? null, 실온: m.roomDays ?? null });

export type Recognition = {
  unitDefaulted: boolean;
  id: string;
  name: string;
  quantity: number;
  unit: string;
  bought: string;
  expiry: string;
  storage: Storage;
  /** 영수증/사진에서 읽은 원래 표현. 사용자가 이름을 확인할 때 보여 준다. */
  rawText?: string;
  /** 서버가 제안한 기준 재료 이름(자동 적용하지 않는다). */
  suggestion?: string;
  /** 기준 재료와 이름이 정확히 일치했는지. false면 날짜를 직접 입력해야 한다. */
  matched?: boolean;
  /** 일치한 기준 재료의 보관 방법별 기본 보관일. 보관 위치를 바꾸면 날짜를 다시 계산한다. */
  days?: StorageDays;
};

export type RecipeResponse = {
  id: string;
  name: string;
  minutes: number;
  ingredients: string[];
  steps: string[];
  matchPercent: number;
  missingIngredients: string[];
  expiringIngredients: string[];
  reason?: string;
};

export type Session = {
  id: string;
  name: string;
  token: string;
};

export type RecognizeKind = 'groceries' | 'receipt';

/** 서버 주소. 비어 있으면 앱은 예시 데이터 모드로 동작한다. */
export const apiConfig = {
  baseUrl: process.env.EXPO_PUBLIC_API_URL ?? '',
};

export const isApiEnabled = () => Boolean(apiConfig.baseUrl.trim());

const REQUEST_TIMEOUT_MS = 15000;
const RECOGNIZE_TIMEOUT_MS = 70000;
const RECOMMENDATION_LIMIT = 10;

// ---- 서버 응답 형태 (docs/api-spec.md) ----
type ServerIngredient = {
  id: number;
  name: string;
  quantity: number;
  unit: string | null;
  category: string | null;
  storageType?: string | null;
  expirationDate: string;
  daysLeft: number;
  createdAt: string;
};

type ServerRecognizedItem = {
  unitDefaulted?: boolean;
  name: string;
  matched: boolean;
  rawText?: string | null;
  quantity: number | null;
  unit: string | null;
  category: string | null;
  defaultDays: number | null;
  frozenDays?: number | null;
  roomDays?: number | null;
  suggestion?: string | null;
};

type ServerRecommendation = {
  recipe: { id: number; name: string };
  score: number;
  ingredientAvailability: Record<string, boolean>;
  expiringIngredientsUsed: string[];
};

type ServerRecipe = {
  id: number;
  name: string;
  cookingTime: string | null;
  ingredients: { name: string; isRequired: boolean }[];
  steps: string[];
};

type RequestOptions = {
  token?: string;
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE';
  body?: unknown;
  form?: FormData;
  timeoutMs?: number;
};

async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  if (!isApiEnabled()) {
    throw new Error('백엔드 주소(EXPO_PUBLIC_API_URL)를 설정해 주세요.');
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), options.timeoutMs ?? REQUEST_TIMEOUT_MS);
  try {
    const headers: Record<string, string> = { Accept: 'application/json' };
    if (options.token) headers.Authorization = 'Bearer ' + options.token;
    if (options.body !== undefined) headers['Content-Type'] = 'application/json';

    const response = await fetch(
      apiConfig.baseUrl.replace(/\/$/, '') + '/api/' + path.replace(/^\//, ''),
      {
        method: options.method || 'GET',
        headers,
        // multipart는 Content-Type(경계 문자열 포함)을 런타임이 정하도록 비워 둔다.
        body: options.form ?? (options.body === undefined ? undefined : JSON.stringify(options.body)),
        signal: controller.signal,
      },
    );

    const text = await response.text();
    if (!response.ok) {
      let message = '';
      try {
        message = (JSON.parse(text) as { message?: string }).message ?? '';
      } catch {
        // JSON이 아니면 상태 코드만 알린다.
      }
      throw new Error(message || '서버 요청 실패 (' + response.status + ')');
    }
    return text ? JSON.parse(text) as T : undefined as T;
  } catch (error) {
    if (error instanceof Error && error.name === 'AbortError') {
      throw new Error('서버 응답 시간이 초과되었습니다.');
    }
    if (error instanceof TypeError) {
      throw new Error('서버에 연결할 수 없습니다. 서버 주소와 같은 Wi-Fi 연결을 확인하세요.');
    }
    throw error;
  } finally {
    clearTimeout(timer);
  }
}

const today = () => {
  const d = new Date();
  return [d.getFullYear(), String(d.getMonth() + 1).padStart(2, '0'), String(d.getDate()).padStart(2, '0')].join('-');
};

const addDays = (days: number) => {
  const d = new Date();
  d.setDate(d.getDate() + days);
  return [d.getFullYear(), String(d.getMonth() + 1).padStart(2, '0'), String(d.getDate()).padStart(2, '0')].join('-');
};

// 서버는 보관 위치를 저장하지 않으므로 목록에서는 모두 냉장으로 보여 준다.
const toIngredient = (r: ServerIngredient): Ingredient => ({
  id: String(r.id),
  name: r.name,
  quantity: r.quantity,
  unit: r.unit ?? '',
  bought: r.createdAt,
  expiry: r.expirationDate,
  storage: storageFromServer(r.storageType),
  category: r.category,
});

const toServerBody = (i: IngredientInput) => ({
  name: i.name,
  quantity: i.quantity,
  unit: i.unit,
  expirationDate: i.expiry,
  storageType: STORAGE_TO_SERVER[i.storage],
});

const toRecognition = (r: ServerRecognizedItem, index: number): Recognition => ({
  unitDefaulted: r.unitDefaulted ?? !r.unit,
  id: 'recognized-' + index,
  name: r.name,
  quantity: r.quantity ?? 1,
  unit: r.unit || '개',
  bought: today(),
  // 기본 보관일을 모르는 재료(직접 추가)는 날짜를 비워 두어 사용자가 입력하게 한다.
  expiry: r.defaultDays != null ? addDays(r.defaultDays) : '',
  storage: '냉장',
  rawText: r.rawText || undefined,
  suggestion: r.suggestion || undefined,
  matched: r.matched,
  days: r.matched ? storageDaysOf(r) : undefined,
});

const parseMinutes = (cookingTime: string | null) => {
  const m = /(\d+)/.exec(cookingTime ?? '');
  return m ? Number(m[1]) : 0;
};

const toRecipe = (rec: ServerRecommendation, detail: ServerRecipe | null): RecipeResponse => {
  const names = Object.keys(rec.ingredientAvailability);
  const missingIngredients = names.filter(name => !rec.ingredientAvailability[name]);
  const urgent = rec.expiringIngredientsUsed;
  return {
    id: String(rec.recipe.id),
    name: rec.recipe.name,
    minutes: parseMinutes(detail?.cookingTime ?? null),
    ingredients: names,
    steps: detail?.steps ?? [],
    matchPercent: names.length ? Math.round(100 * (names.length - missingIngredients.length) / names.length) : 0,
    missingIngredients,
    expiringIngredients: urgent,
    reason: urgent.length ? '임박 재료 활용: ' + urgent.join(', ') : undefined,
  };
};

export const fridgeApi = {
  searchIngredients: async (name: string) => {
    const query = name.trim();
    const search = (value: string) =>
      request<IngredientMaster[]>('ingredient-master?query=' + encodeURIComponent(value));
    const items = await search(query);
    const compact = query.replace(/\s+/g, '');
    return items.length || compact === query ? items : search(compact);
  },

  login: (id: string, password: string) =>
    request<Session>('auth/login', { method:'POST', body:{id, password} }),

  signup: (id: string, password: string, name: string) =>
    request<Session>('auth/signup', { method:'POST', body:{id, password, name} }),

  kakaoNativeLogin: (accessToken: string) =>
    request<Session>('auth/kakao/native', { method:'POST', body:{accessToken} }),

  deleteAccount: (token: string) =>
    request<void>('auth/account', { method:'DELETE', token }),

  logout: (token: string) => request<void>('auth/logout', { method:'POST', token }),

  list: async (token: string) =>
    (await request<ServerIngredient[]>('ingredients', {token})).map(toIngredient),

  create: async (ingredient: IngredientInput, token: string) =>
    toIngredient(await request<ServerIngredient>('ingredients', { method: 'POST', token, body: toServerBody(ingredient) })),

  update: async (id: string, ingredient: IngredientInput, token: string) =>
    toIngredient(await request<ServerIngredient>('ingredients/' + encodeURIComponent(id), {
      method: 'PUT', token, body: toServerBody(ingredient),
    })),

  remove: (id: string, token: string) =>
    request<void>('ingredients/' + encodeURIComponent(id), { method: 'DELETE', token }),

  recognize: async (photo: ImagePickerAsset, kind: RecognizeKind, token: string) => {
    const form = new FormData();
    const file = photo.file ?? new ExpoFile(photo.uri);
    form.append('image', file, file.name);
    form.append('type', kind);
    const result = await request<{ items: ServerRecognizedItem[] }>('ingredients/recognize', {
      method: 'POST', token, form, timeoutMs: RECOGNIZE_TIMEOUT_MS,
    });
    return result.items.map(toRecognition);
  },

  /** 서버에 일괄 등록 API가 없어 한 건씩 등록한다. 실패한 항목의 순서(0부터)를 돌려준다. */
  registerBatch: async (ingredients: IngredientInput[], token: string) => {
    const failed: number[] = [];
    for (const [index, ingredient] of ingredients.entries()) {
      try {
        await request<ServerIngredient>('ingredients', { method: 'POST', token, body: toServerBody(ingredient) });
      } catch {
        failed.push(index);
      }
    }
    return failed;
  },

  // 추천 목록에는 단계와 재료가 없어 레시피 상세를 함께 불러온다. 상세 호출이 실패해도 추천은 보여 준다.
  recommendations: async (token: string) => {
    const recs = await request<ServerRecommendation[]>('recommendations?limit=' + RECOMMENDATION_LIMIT, {token});
    const details = await Promise.allSettled(
      recs.map(r => request<ServerRecipe>('recipes/' + r.recipe.id)),
    );
    return recs.map((rec, i) => {
      const d = details[i];
      return toRecipe(rec, d.status === 'fulfilled' ? d.value : null);
    });
  },
};
