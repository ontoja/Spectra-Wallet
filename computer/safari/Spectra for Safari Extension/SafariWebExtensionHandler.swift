import SafariServices

class SafariWebExtensionHandler: NSObject, NSExtensionRequestHandling {
    func beginRequest(with context: NSExtensionContext) {
        let given = (context.inputItems.first as? NSExtensionItem)?.userInfo?[SFExtensionMessageKey] as? [String: Any] ?? [:]
        Task {
            let reply = NSExtensionItem()
            reply.userInfo = [SFExtensionMessageKey: await Touch.answer(given)]
            context.completeRequest(returningItems: [reply])
        }
    }
}
