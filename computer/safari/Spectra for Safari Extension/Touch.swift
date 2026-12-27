import CryptoKit
import Foundation
import LocalAuthentication

enum Touch {
    static func answer(_ given: [String: Any]) async -> [String: Any] {
        switch given["do"] as? String {
        case "look": ["way": way]
        case "make": make()
        case "sign": await sign(given)
        case "open": await open(given)
        default: ["error": "failed"]
        }
    }

    private static var way: String {
        let context = LAContext()
        if SecureEnclave.isAvailable, context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil) { return "touch" }
        return SecureEnclave.isAvailable && context.canEvaluatePolicy(.deviceOwnerAuthentication, error: nil) ? "password" : "none"
    }

    private static func make() -> [String: Any] {
        let way = Touch.way
        guard way != "none", let rule = SecAccessControlCreateWithFlags(nil, kSecAttrAccessibleWhenUnlockedThisDeviceOnly, [.privateKeyUsage, way == "touch" ? .biometryCurrentSet : .devicePasscode], nil),
              let key = try? SecureEnclave.P256.Signing.PrivateKey(accessControl: rule) else { return ["error": "failed"] }
        return ["key": key.dataRepresentation.base64EncodedString(), "public": web(key.publicKey.x963Representation), "way": way]
    }

    private static func sign(_ given: [String: Any]) async -> [String: Any] {
        guard let kept = (given["key"] as? String).flatMap({ Data(base64Encoded: $0) }), let text = given["text"] as? String else { return ["error": "failed"] }
        let context = asking(given)
        context.localizedFallbackTitle = ""
        return await Task.detached {
            do {
                let key = try SecureEnclave.P256.Signing.PrivateKey(dataRepresentation: kept, authenticationContext: context)
                return ["proof": web(try key.signature(for: Data(text.utf8)).derRepresentation)]
            } catch {
                return ["error": reason(error)]
            }
        }.value
    }

    private static func open(_ given: [String: Any]) async -> [String: Any] {
        let context = asking(given)
        do {
            return ["open": try await context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: context.localizedReason)]
        } catch {
            return ["error": reason(error)]
        }
    }

    private static func asking(_ given: [String: Any]) -> LAContext {
        let context = LAContext()
        let words = (given["reason"] as? String ?? "").prefix(140)
        context.localizedReason = words.isEmpty ? "use your wallet" : String(words)
        return context
    }

    private static func reason(_ error: any Error) -> String {
        guard let code = (error as? LAError)?.code else { return "failed" }
        return [.userCancel, .systemCancel, .appCancel, .userFallback].contains(code) ? "cancelled" : "failed"
    }

    private static func web(_ data: Data) -> String {
        data.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }
}
