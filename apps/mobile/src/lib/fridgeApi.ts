export type Storage = '냉장' | '냉동' | '실온';

export type IngredientInput = {
  name: string;
  quantity: number;
  unit: string;
  bought: string;
  expiry: string;
  storage: Storage;
};

export type Ingredient = IngredientInput & { id: string };

export type Recognition = {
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
};

export type RecipeResponse = {
  id: string;
  name: string;
  minutes: number;
  ingredients: string[];
  steps: string[];
  matchPercent: number;
  missingIngredients: string[];
  urgentIngredientCount: number;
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

// 서버는 MVP에서 인증 없이 사용자 1명(냉장고 1개)만 쓴다. 토큰은 앱 내부 표식일 뿐 서버로 보내지 않는다.
const LOCAL_TOKEN = 'local';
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
  expirationDate: string;
  daysLeft: number;
  createdAt: string;
};

type ServerRecognizedItem = {
  name: string;
  matched: boolean;
  rawText?: string | null;
  quantity: number | null;
  unit: string | null;
  category: string | null;
  defaultDays: number | null;
  suggestion?: string | null;
};

type ServerRecommendation = {
  recipe: { id: number; name: string };
  score: number;
  ownedIngredients: string[];
  missingIngredients: string[];
  expiringIngredientsUsed: string[];
  matchedCount: number;
  totalCount: number;
};

type ServerRecipe = {
  id: number;
  name: string;
  cookingTime: string | null;
  ingredients: { name: string; isRequired: boolean }[];
  steps: string[];
};

type RequestOptions = {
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
  storage: '냉장',
});

const toServerBody = (i: IngredientInput) => ({
  name: i.name,
  quantity: i.quantity,
  unit: i.unit,
  expirationDate: i.expiry,
});

const toRecognition = (r: ServerRecognizedItem, index: number): Recognition => ({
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
});

const parseMinutes = (cookingTime: string | null) => {
  const m = /(\d+)/.exec(cookingTime ?? '');
  return m ? Number(m[1]) : 0;
};

const toRecipe = (rec: ServerRecommendation, detail: ServerRecipe | null): RecipeResponse => {
  const names = detail
    ? [...new Set(detail.ingredients.map(i => i.name))]
    : [...new Set([...rec.ownedIngredients, ...rec.missingIngredients])];
  const urgent = rec.expiringIngredientsUsed;
  return {
    id: String(rec.recipe.id),
    name: rec.recipe.name,
    minutes: parseMinutes(detail?.cookingTime ?? null),
    ingredients: names,
    steps: detail?.steps ?? [],
    matchPercent: rec.totalCount > 0 ? Math.round((100 * rec.matchedCount) / rec.totalCount) : 0,
    missingIngredients: rec.missingIngredients,
    urgentIngredientCount: urgent.length,
    reason: urgent.length ? '임박 재료 활용: ' + urgent.join(', ') : undefined,
  };
};

export const fridgeApi = {
  // 서버에 인증이 없으므로 입력한 아이디로 앱 내부 세션만 만든다.
  login: async (id: string, _password: string): Promise<Session> => ({ id, name: id, token: LOCAL_TOKEN }),

  signup: async (id: string, _password: string, name: string): Promise<Session> => ({ id, name, token: LOCAL_TOKEN }),

  list: async (_token: string) =>
    (await request<ServerIngredient[]>('ingredients')).map(toIngredient),

  create: async (ingredient: IngredientInput, _token: string) =>
    toIngredient(await request<ServerIngredient>('ingredients', { method: 'POST', body: toServerBody(ingredient) })),

  update: async (id: string, ingredient: IngredientInput, _token: string) =>
    toIngredient(await request<ServerIngredient>('ingredients/' + encodeURIComponent(id), {
      method: 'PUT', body: toServerBody(ingredient),
    })),

  remove: (id: string, _token: string) =>
    request<void>('ingredients/' + encodeURIComponent(id), { method: 'DELETE' }),

  recognize: async (uri: string, mimeType: string, kind: RecognizeKind, _token: string) => {
    const form = new FormData();
    // React Native는 {uri, name, type} 객체를 파일 파트로 보낸다.
    form.append('image', { uri, name: 'photo.jpg', type: mimeType } as unknown as Blob);
    form.append('type', kind);
    const result = await request<{ items: ServerRecognizedItem[] }>('ingredients/recognize', {
      method: 'POST', form, timeoutMs: RECOGNIZE_TIMEOUT_MS,
    });
    return result.items.map(toRecognition);
  },

  /** 서버에 일괄 등록 API가 없어 한 건씩 등록한다. 실패한 항목의 순서(0부터)를 돌려준다. */
  registerBatch: async (ingredients: IngredientInput[], _token: string) => {
    const failed: number[] = [];
    for (const [index, ingredient] of ingredients.entries()) {
      try {
        await request<ServerIngredient>('ingredients', { method: 'POST', body: toServerBody(ingredient) });
      } catch {
        failed.push(index);
      }
    }
    return failed;
  },

  // 추천 목록에는 단계와 재료가 없어 레시피 상세를 함께 불러온다. 상세 호출이 실패해도 추천은 보여 준다.
  recommendations: async (_token: string) => {
    const recs = await request<ServerRecommendation[]>('recommendations?limit=' + RECOMMENDATION_LIMIT);
    const details = await Promise.allSettled(
      recs.map(r => request<ServerRecipe>('recipes/' + r.recipe.id)),
    );
    return recs.map((rec, i) => {
      const d = details[i];
      return toRecipe(rec, d.status === 'fulfilled' ? d.value : null);
    });
  },
};
