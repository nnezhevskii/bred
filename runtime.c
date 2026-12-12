#include <stdio.h>
#include <stdlib.h>
#include <stdbool.h>
#include <time.h>
#include <string.h>
#include <math.h>
#include <stdint.h>
#include <limits.h>
#include <stdio.h>

#ifdef _WIN32
#include <windows.h>
#else
#include <sys/time.h>
#endif

char *STRING_POOL = NULL;
size_t string_pool_offset = 0;
const size_t POOL_SIZE = 1024 * 1024 * 16; // 16 МБ

typedef struct {
    const char* data;
    size_t length;
} String;

void init_runtime() {
    STRING_POOL = (char*)malloc(POOL_SIZE);
    if (!STRING_POOL) {
        fprintf(stderr, "String pool overflow\n");
        exit(1);
    }
}

String create_string(const char *origin, size_t len) {
    size_t needed = len + 1;

    if (string_pool_offset + needed > POOL_SIZE) {
        fprintf(stderr, "String pool overflow!\n");
        exit(1);
    }

    char* result = STRING_POOL + string_pool_offset;
    string_pool_offset += needed;

    memcpy(result, origin, len);
    result[len] = '\0';

    String s = { .data = result, .length = len };
    return s;
}

String concat(String s1, String s2) {
size_t new_len = s1.length + s2.length;
    size_t needed = new_len + 1;

    if (string_pool_offset + needed > POOL_SIZE) {
        fprintf(stderr, "run out of poll\n");
        exit(1);
    }

    char* result = STRING_POOL + string_pool_offset;
    string_pool_offset += needed;

    memcpy(result, s1.data, s1.length);
    memcpy(result + s1.length, s2.data, s2.length);

    result[new_len] = '\0';

    String s = { .data = result, .length = new_len };
    return s;
}

String readString() {
    #define READ_STRING_MAX_SIZE 1024
    char buff[READ_STRING_MAX_SIZE];

    if (fgets(buff, READ_STRING_MAX_SIZE, stdin) == NULL) {
        String empty = { .data = "", .length = 0 };
        return empty;
    }
    size_t len = strlen(buff);
    if (len > 0 && buff[len - 1] == '\n') {
        buff[len - 1] = '\0';
        len--;
    }

    if (len == 0) {
        String empty = { .data = "", .length = 0 };
        return empty;
    }
    #undef READ_STRING_MAX_SIZE
    return create_string(buff, len);
}

void println(String str) {
    if (str.data) fwrite(str.data, 1, str.length, stdout);
    putchar('\n');
}

// Strings are UTF-8 byte sequences; comparison includes embedded NUL bytes.
int bred_compare_string(String left, String right) {
    size_t common = left.length < right.length ? left.length : right.length;
    int compared = common ? memcmp(left.data, right.data, common) : 0;
    if (compared) return compared;
    return (left.length > right.length) - (left.length < right.length);
}

static size_t get_int_string_len(int val) {
    if (val == 0) return 1;

    size_t len = 0;
    long long n = val;

    if (n < 0) {
        len++; // Место под минус
        n = -n;
    }

    while (n > 0) {
        len++;
        n /= 10;
    }
    return len;
}

int readInt() {
    int val = 0;
#if defined(_MSC_VER)
    if (scanf_s("%d", &val) != 1) {
#else
    if (scanf("%d", &val) != 1) {
#endif
        int next;
        while ((next = getchar()) != '\n' && next != EOF) { }
    }
    return val;
}

String intToString(int val) {
    size_t len = get_int_string_len(val);
    size_t needed = len + 1;

    if (string_pool_offset + needed > POOL_SIZE) {
        fprintf(stderr, "run out of poll!\n");
        exit(1);
    }

    char* result = STRING_POOL + string_pool_offset;
    string_pool_offset += needed;

    result[len] = '\0';

    long long n = val;
    int is_negative = 0;

    if (n < 0) {
        is_negative = 1;
        n = -n;
    }

    size_t i = len;
    if (n == 0) {
        result[0] = '0';
    } else {
        while (n > 0) {
            i--;
            result[i] = '0' + (n % 10);
            n /= 10;
        }
        if (is_negative) {
            result[0] = '-';
        }
    }

    String s = { .data = result, .length = len };
    return s;
}

static unsigned long long unsigned_abs_long_long(long long val) {
    if (val < 0) {
        return (unsigned long long)(-(val + 1)) + 1ULL;
    }
    return (unsigned long long)val;
}

static size_t get_long_string_len(long long val) {
    unsigned long long n = unsigned_abs_long_long(val);
    size_t len = val < 0 ? 1 : 0;

    if (n == 0) return len + 1;

    while (n > 0) {
        len++;
        n /= 10ULL;
    }
    return len;
}

String longToString(long long val) {
    size_t len = get_long_string_len(val);
    size_t needed = len + 1;

    if (string_pool_offset + needed > POOL_SIZE) {
        fprintf(stderr, "run out of poll!\n");
        exit(1);
    }

    char* result = STRING_POOL + string_pool_offset;
    string_pool_offset += needed;

    result[len] = '\0';

    unsigned long long n = unsigned_abs_long_long(val);
    size_t i = len;
    if (n == 0) {
        result[0] = '0';
    } else {
        while (n > 0) {
            i--;
            result[i] = '0' + (n % 10ULL);
            n /= 10ULL;
        }
        if (val < 0) {
            result[0] = '-';
        }
    }

    String s = { .data = result, .length = len };
    return s;
}

String doubleToString(double val) {
    const int precision = 6;

    if (isnan(val)) {
        return create_string("NaN", 3);
    }
    if (isinf(val)) {
        return val < 0 ? create_string("-Inf", 4) : create_string("Inf", 3);
    }

    char buff[512];

    int is_negative = 0;
    if (val < 0) {
        is_negative = 1;
        val = -val;
    }

    double multiplier = 1.0;
    for (int i = 0; i < precision; i++) multiplier *= 10.0;
    val = round(val * multiplier) / multiplier;

    long long integral_part = (long long)val;
    double fractional_part_raw = val - (double)integral_part;
    long long fractional_part = (long long)round(fractional_part_raw * multiplier);

    if (fractional_part >= multiplier) {
        integral_part += 1;
        fractional_part = 0;
    }

    size_t i = 511;
    buff[i] = '\0';

    if (precision > 0) {
        long long temp_frac = fractional_part;
        for (int j = 0; j < precision; j++) {
            i--;
            buff[i] = '0' + (temp_frac % 10);
            temp_frac /= 10;
        }
        i--;
        buff[i] = '.'; // Поставили точку
    }

    if (integral_part == 0) {
        i--;
        buff[i] = '0';
    } else {
        long long temp_int = integral_part;
        while (temp_int > 0) {
            i--;
            buff[i] = '0' + (temp_int % 10);
            temp_int /= 10;
        }
    }

    if (is_negative) {
        i--;
        buff[i] = '-';
    }

    size_t final_len = 511 - i;
    return create_string(&buff[i], final_len);
}

// 18. random(min, max) -> Int
int random(int min, int max) {
    return rand() % (max - min + 1) + min;
}

int checked_add_i32(int a, int b, const char *position) {
    int64_t result = (int64_t)a + b;
    if (result < INT32_MIN || result > INT32_MAX) {
        fprintf(stderr, "Integer overflow at %s\n", position);
        exit(1);
    }
    return (int) result;
}

long long currentTimeMillis() {
#ifdef _WIN32
    FILETIME file_time;
    ULARGE_INTEGER ticks;
    const unsigned long long unix_epoch_offset = 116444736000000000ULL;

    GetSystemTimeAsFileTime(&file_time);
    ticks.LowPart = file_time.dwLowDateTime;
    ticks.HighPart = file_time.dwHighDateTime;

    return (long long)((ticks.QuadPart - unix_epoch_offset) / 10000ULL);
#else
    struct timeval time_value;

    gettimeofday(&time_value, NULL);
    return (long long)time_value.tv_sec * 1000LL + (long long)time_value.tv_usec / 1000LL;
#endif
}
