import SwiftUI
import Foundation
import UIKit

@MainActor
final class AppDelegate: NSObject, UIApplicationDelegate {
    let grocery = Grocery()
}

@main
struct GroceryApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate

    var body: some Scene {
        WindowGroup {
            content
        }
    }

    @ViewBuilder
    private var content: some View {
        #if DEBUG
        if ProcessInfo.processInfo.environment["GROCERY_PICTURE"] == "chat-pieces" {
            ChatPiecesPicturePage()
        } else {
            mainScreen
        }
        #else
        mainScreen
        #endif
    }

    private var mainScreen: some View {
        GroceryScreen(model: delegate.grocery)
            .onOpenURL { url in delegate.grocery.handleIncomingURL(url) }
    }
}
