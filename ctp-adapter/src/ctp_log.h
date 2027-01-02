#pragma once

#include <algorithm>
#include <atomic>
#include <cctype>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdint>
#include <cstdlib>
#include <ctime>
#include <deque>
#include <filesystem>
#include <fstream>
#include <initializer_list>
#include <iomanip>
#include <iostream>
#include <mutex>
#include <sstream>
#include <string>
#include <string_view>
#include <thread>
#include <type_traits>
#include <utility>
#include <variant>
#include <vector>

#include <pthread.h>
#include <unistd.h>

namespace qf::log {

enum class Level { Trace, Debug, Info, Warn, Error, Critical };

/// One JSONL field. Numeric values stay JSON numbers.
struct Field {
    std::string key;
    std::variant<std::string, std::int64_t, std::uint64_t, double, bool> value;

    Field(std::string fieldKey, std::string fieldValue)
        : key(std::move(fieldKey)), value(std::move(fieldValue)) {}
    Field(std::string fieldKey, const char* fieldValue)
        : key(std::move(fieldKey)), value(std::string(fieldValue == nullptr ? "" : fieldValue)) {}
    Field(std::string fieldKey, std::string_view fieldValue)
        : key(std::move(fieldKey)), value(std::string(fieldValue)) {}
    Field(std::string fieldKey, int fieldValue)
        : key(std::move(fieldKey)), value(static_cast<std::int64_t>(fieldValue)) {}
    Field(std::string fieldKey, std::int64_t fieldValue)
        : key(std::move(fieldKey)), value(fieldValue) {}
    Field(std::string fieldKey, std::uint64_t fieldValue)
        : key(std::move(fieldKey)), value(fieldValue) {}
    Field(std::string fieldKey, double fieldValue)
        : key(std::move(fieldKey)), value(fieldValue) {}
    Field(std::string fieldKey, float fieldValue)
        : key(std::move(fieldKey)), value(static_cast<double>(fieldValue)) {}
    Field(std::string fieldKey, bool fieldValue)
        : key(std::move(fieldKey)), value(fieldValue) {}
    template <typename T,
              std::enable_if_t<std::is_integral_v<T> && std::is_signed_v<T> &&
                                   !std::is_same_v<T, bool> && !std::is_same_v<T, int> &&
                                   !std::is_same_v<T, std::int64_t>,
                               int> = 0>
    Field(std::string fieldKey, T fieldValue)
        : key(std::move(fieldKey)), value(static_cast<std::int64_t>(fieldValue)) {}
    template <typename T,
              std::enable_if_t<std::is_integral_v<T> && std::is_unsigned_v<T> &&
                                   !std::is_same_v<T, bool> &&
                                   !std::is_same_v<T, std::uint64_t>,
                               int> = 0>
    Field(std::string fieldKey, T fieldValue)
        : key(std::move(fieldKey)), value(static_cast<std::uint64_t>(fieldValue)) {}
};

namespace detail {

inline std::string json_escape(std::string_view value) {
    std::string out;
    out.reserve(value.size() + 8);
    for (const unsigned char c : value) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) {
                    std::ostringstream escaped;
                    escaped << "\\u" << std::hex << std::setw(4) << std::setfill('0')
                            << static_cast<int>(c);
                    out += escaped.str();
                } else {
                    out.push_back(static_cast<char>(c));
                }
                break;
        }
    }
    return out;
}

inline std::string lower(std::string_view value) {
    std::string out;
    out.reserve(value.size());
    for (const unsigned char c : value) {
        out.push_back(static_cast<char>(std::tolower(c)));
    }
    return out;
}

inline bool sensitive(std::string_view key) {
    const std::string name = lower(key);
    return name.find("password") != std::string::npos ||
           name.find("auth_code") != std::string::npos ||
           name.find("app_id") != std::string::npos ||
           name.find("secret") != std::string::npos ||
           name.find("token") != std::string::npos;
}

inline std::string event_type(std::string_view event) {
    std::vector<std::string_view> segments;
    std::size_t start = 0;
    while (start <= event.size()) {
        const std::size_t dot = event.find('.', start);
        const std::size_t end = dot == std::string_view::npos ? event.size() : dot;
        segments.push_back(event.substr(start, end - start));
        if (dot == std::string_view::npos) break;
        start = dot + 1;
    }
    for (const auto segment : segments) {
        if (segment == "order" || segment == "trade" || segment == "fill") return "order";
    }
    for (const auto segment : segments) {
        if (segment == "md" || segment == "market" || segment == "marketdata"
            || segment == "market_data") return "market_data";
    }
    for (const auto segment : segments) {
        if (segment == "rms") return "rms";
    }
    for (const auto segment : segments) {
        if (segment == "transport" || segment.find("aeron") != std::string_view::npos ||
            segment.find("frame") != std::string_view::npos ||
            segment.find("backpressure") != std::string_view::npos) {
            return "transport";
        }
    }
    for (const auto segment : segments) {
        if (segment.find("account") != std::string_view::npos) return "account";
    }
    for (const auto segment : segments) {
        if (segment.find("session") != std::string_view::npos ||
            segment.find("login") != std::string_view::npos ||
            segment.rfind("start", 0) == 0) {
            return "session";
        }
    }
    for (const auto segment : segments) {
        if (segment.find("query") != std::string_view::npos ||
            segment.find("position") != std::string_view::npos) {
            return "account";
        }
    }
    if (event.find("aeron") != std::string_view::npos ||
        event.find("backpressure") != std::string_view::npos ||
        event.find("frame") != std::string_view::npos) {
        return "transport";
    }
    if (event.find("account") != std::string_view::npos) return "account";
    return "system";
}

inline std::string level_name(Level level) {
    switch (level) {
        case Level::Trace: return "TRACE";
        case Level::Debug: return "DEBUG";
        case Level::Info: return "INFO";
        case Level::Warn: return "WARN";
        case Level::Error: return "ERROR";
        case Level::Critical: return "CRITICAL";
    }
    return "INFO";
}

inline std::string now_iso8601() {
    const auto now = std::chrono::system_clock::now();
    const std::time_t seconds = std::chrono::system_clock::to_time_t(now);
    std::tm utc{};
    gmtime_r(&seconds, &utc);
    char date[32];
    std::strftime(date, sizeof(date), "%Y-%m-%dT%H:%M:%S", &utc);
    const auto millis = std::chrono::duration_cast<std::chrono::milliseconds>(
                            now.time_since_epoch()).count() % 1000;
    std::ostringstream out;
    out << date << '.' << std::setw(3) << std::setfill('0') << millis << 'Z';
    return out.str();
}

inline std::string thread_name() {
#if defined(__linux__)
    char name[32]{};
    if (pthread_getname_np(pthread_self(), name, sizeof(name)) == 0 && name[0] != '\0') {
        return name;
    }
#endif
    std::ostringstream out;
    out << std::this_thread::get_id();
    return out.str();
}

inline std::string host_name() {
    char host[256]{};
    if (gethostname(host, sizeof(host)) == 0 && host[0] != '\0') return host;
    return "unknown";
}

inline std::string env_value(const char* key) {
    const char* value = std::getenv(key);
    return value == nullptr ? std::string() : std::string(value);
}

inline std::string fit_text(std::string value, std::size_t maxBytes = 4096) {
    if (value.size() <= maxBytes) return value;
    value.resize(maxBytes);
    while (!value.empty() && (static_cast<unsigned char>(value.back()) & 0xC0) == 0x80) {
        value.pop_back();
    }
    return value;
}

inline std::string field_value(const Field& field) {
    if (sensitive(field.key)) return "\"***\"";
    if (std::holds_alternative<std::string>(field.value)) {
        return "\"" + json_escape(fit_text(std::get<std::string>(field.value))) + "\"";
    }
    if (std::holds_alternative<std::int64_t>(field.value)) {
        return std::to_string(std::get<std::int64_t>(field.value));
    }
    if (std::holds_alternative<std::uint64_t>(field.value)) {
        return std::to_string(std::get<std::uint64_t>(field.value));
    }
    if (std::holds_alternative<bool>(field.value)) {
        return std::get<bool>(field.value) ? "true" : "false";
    }
    const double number = std::get<double>(field.value);
    if (!std::isfinite(number)) return "null";
    std::ostringstream out;
    out << std::setprecision(17) << number;
    return out.str();
}

}  // namespace detail

class Logger {
public:
    static constexpr std::size_t kMaxQueue = 8192;
    static constexpr std::uintmax_t kMaxFileBytes = 100ULL * 1024 * 1024;
    static constexpr int kMaxBackups = 5;

    static Logger& instance() {
        static Logger logger;
        return logger;
    }

    void configure(std::string service, std::string instanceName = {}, std::string filePath = {}) {
        std::lock_guard<std::mutex> lock(mutex_);
        service_ = service.empty() ? "ctp-adapter" : std::move(service);
        deployEnv_ = detail::env_value("QF_DEPLOY_ENV");
        if (deployEnv_.empty()) deployEnv_ = "unknown";
        const std::string envInstance = detail::env_value("QF_LOG_INSTANCE");
        if (instanceName.empty()) instanceName = envInstance;
        instance_ = instanceName.empty() ? detail::host_name() : std::move(instanceName);
        if (filePath.empty()) filePath = detail::env_value("QF_LOG_FILE");
        filePath_ = std::move(filePath);
        fileInitialized_ = false;
        if (file_.is_open()) file_.close();
    }

    void set_level(Level level) { level_.store(static_cast<int>(level), std::memory_order_relaxed); }

    void log(Level level, std::string_view event, std::initializer_list<Field> fields = {}) {
        if (static_cast<int>(level) < level_.load(std::memory_order_relaxed)) return;
        std::string line = format(level, event, fields);
        std::lock_guard<std::mutex> lock(mutex_);
        if (queue_.size() >= kMaxQueue && level < Level::Warn) {
            ++dropped_;
            return;
        }
        queue_.push_back(Entry{level, std::move(line)});
        ++queued_;
        notEmpty_.notify_one();
    }

    void flush() {
        std::unique_lock<std::mutex> lock(mutex_);
        drained_.wait(lock, [this] { return queue_.empty() && !writing_; });
        if (file_.is_open()) file_.flush();
    }

    struct Stats {
        std::uint64_t queued{0};
        std::uint64_t written{0};
        std::uint64_t dropped{0};
    };

    Stats stats() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return Stats{queued_, written_, dropped_};
    }

    ~Logger() {
        {
            std::lock_guard<std::mutex> lock(mutex_);
            stopping_ = true;
        }
        notEmpty_.notify_all();
        if (worker_.joinable()) worker_.join();
        if (file_.is_open()) {
            file_.flush();
            file_.close();
        }
    }

private:
    struct Entry {
        Level level;
        std::string line;
    };

    Logger() : worker_([this] { run(); }) {}

    static std::string context_value(std::string& value, const char* fallback) {
        return value.empty() ? fallback : value;
    }

    std::string format(Level level, std::string_view event, std::initializer_list<Field> fields) {
        std::string service;
        std::string instance;
        std::string deployEnv;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            service = context_value(service_, "ctp-adapter");
            instance = context_value(instance_, "unknown");
            deployEnv = context_value(deployEnv_, "unknown");
        }
        bool hasMessage = false;
        bool hasType = false;
        for (const auto& field : fields) {
            hasMessage = hasMessage || field.key == "message";
            hasType = hasType || field.key == "type";
        }
        std::ostringstream json;
        json << "{\"schema_version\":\"1\",\"deploy_env\":\"" << detail::json_escape(deployEnv)
             << "\",\"ts\":\"" << detail::now_iso8601()
             << "\",\"level\":\"" << detail::level_name(level)
             << "\",\"service\":\"" << detail::json_escape(service)
             << "\",\"instance\":\"" << detail::json_escape(instance)
             << "\",\"host\":\"" << detail::json_escape(detail::host_name())
             << "\",\"pid\":" << static_cast<long long>(getpid())
             << ",\"thread\":\"" << detail::json_escape(detail::thread_name()) << "\"";
        if (!hasType) json << ",\"type\":\"" << detail::event_type(event) << "\"";
        json << ",\"event\":\"" << detail::json_escape(event) << "\"";
        if (!hasMessage) json << ",\"message\":\"" << detail::json_escape(event) << "\"";
        for (const auto& field : fields) {
            json << ",\"" << detail::json_escape(field.key) << "\":" << detail::field_value(field);
        }
        json << '}';
        return json.str();
    }

    void rotate_if_needed(const std::string& line) {
        if (filePath_.empty()) return;
        if (!fileInitialized_) {
            const std::filesystem::path path(filePath_);
            if (path.has_parent_path()) {
                std::error_code error;
                std::filesystem::create_directories(path.parent_path(), error);
            }
            file_.open(filePath_, std::ios::app | std::ios::binary);
            fileInitialized_ = true;
        }
        if (!file_.is_open()) return;
        std::error_code error;
        const auto currentSize = std::filesystem::file_size(filePath_, error);
        if (!error && currentSize + line.size() + 1 > kMaxFileBytes) {
            file_.flush();
            file_.close();
            for (int backup = kMaxBackups - 1; backup >= 1; --backup) {
                const std::string from = filePath_ + "." + std::to_string(backup);
                const std::string to = filePath_ + "." + std::to_string(backup + 1);
                std::filesystem::remove(to, error);
                std::filesystem::rename(from, to, error);
            }
            std::filesystem::remove(filePath_ + "." + std::to_string(kMaxBackups), error);
            std::filesystem::rename(filePath_, filePath_ + ".1", error);
            file_.open(filePath_, std::ios::trunc | std::ios::binary);
        }
    }

    void write_line(const Entry& entry) {
        std::cerr << entry.line << '\n';
        std::cerr.flush();
        rotate_if_needed(entry.line);
        if (file_.is_open()) {
            file_ << entry.line << '\n';
            file_.flush();
        }
    }

    void run() {
        for (;;) {
            Entry entry{Level::Info, {}};
            {
                std::unique_lock<std::mutex> lock(mutex_);
                notEmpty_.wait(lock, [this] { return stopping_ || !queue_.empty(); });
                if (queue_.empty()) {
                    if (stopping_) return;
                    continue;
                }
                entry = std::move(queue_.front());
                queue_.pop_front();
                writing_ = true;
                ++written_;
            }
            write_line(entry);
            {
                std::lock_guard<std::mutex> lock(mutex_);
                writing_ = false;
                if (queue_.empty()) drained_.notify_all();
            }
        }
    }

    mutable std::mutex mutex_;
    std::condition_variable notEmpty_;
    std::condition_variable drained_;
    std::deque<Entry> queue_;
    std::thread worker_;
    bool stopping_{false};
    bool writing_{false};
    bool fileInitialized_{false};
    std::string service_{"ctp-adapter"};
    std::string instance_;
    std::string deployEnv_{"unknown"};
    std::string filePath_;
    std::ofstream file_;
    std::atomic<int> level_{static_cast<int>(Level::Info)};
    std::uint64_t queued_{0};
    std::uint64_t written_{0};
    std::uint64_t dropped_{0};
};

inline Logger& logger() { return Logger::instance(); }

inline std::string deploy_environment() { return detail::env_value("QF_DEPLOY_ENV"); }
inline std::string deploy_data_root() { return detail::env_value("QF_DATA_ROOT"); }

inline void init(std::string service, std::string instance = {}, std::string filePath = {}) {
    logger().configure(std::move(service), std::move(instance), std::move(filePath));
}

inline void set_level(Level level) { logger().set_level(level); }
inline void flush() { logger().flush(); }
inline auto stats() { return logger().stats(); }

inline void trace(std::string_view event, std::initializer_list<Field> fields = {}) {
    logger().log(Level::Trace, event, fields);
}
inline void debug(std::string_view event, std::initializer_list<Field> fields = {}) {
    logger().log(Level::Debug, event, fields);
}
inline void info(std::string_view event, std::initializer_list<Field> fields = {}) {
    logger().log(Level::Info, event, fields);
}
inline void warn(std::string_view event, std::initializer_list<Field> fields = {}) {
    logger().log(Level::Warn, event, fields);
}
inline void error(std::string_view event, std::initializer_list<Field> fields = {}) {
    logger().log(Level::Error, event, fields);
}
inline void critical(std::string_view event, std::initializer_list<Field> fields = {}) {
    logger().log(Level::Critical, event, fields);
}

}  // namespace qf::log
